package com.sdcote.gpxlab.data;

import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.poi.Poi;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import coyote.commons.log.Log;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.Link;
import io.jenetics.jpx.WayPoint;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Static repository for GPX 1.1 waypoints stored in an embedded H2 database. Each waypoint has a
 * database-generated ID and one row containing all standard {@code wptType} fields. The file database
 * defaults to {@code ./db/PointOfInterest}.
 */
public abstract class PointOfInterest {
    private static final String DATABASE_NAME = "PointOfInterest";
    private static final String JDBC_URL_PREFIX = "jdbc:h2:file:";
    private static final String JDBC_URL_OPTIONS = ";AUTO_SERVER=TRUE";
    private static final String POI_TABLE = "poi";
    private static final String CREATE_POI_TABLE = "CREATE TABLE IF NOT EXISTS " + POI_TABLE + " ("
            + "\"id\" BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, "
            + "\"latitude\" DOUBLE PRECISION NOT NULL CHECK (\"latitude\" BETWEEN -90 AND 90), "
            + "\"longitude\" DOUBLE PRECISION NOT NULL CHECK (\"longitude\" BETWEEN -180 AND 180), "
            + "\"elevation\" DOUBLE PRECISION, \"time\" TIMESTAMP WITH TIME ZONE, "
            + "\"magvar\" DOUBLE PRECISION, \"geoidheight\" DOUBLE PRECISION, \"name\" CLOB, "
            + "\"cmt\" CLOB, \"desc\" CLOB, \"src\" CLOB, \"link\" CLOB, \"sym\" CLOB, "
            + "\"type\" CLOB, \"fix\" VARCHAR(16), \"sat\" INTEGER, \"hdop\" DOUBLE PRECISION, "
            + "\"vdop\" DOUBLE PRECISION, \"pdop\" DOUBLE PRECISION, \"ageofdgpsdata\" DECIMAL(30, 9), "
            + "\"dgpsid\" INTEGER)";
    private static final String CREATE_COORDINATE_INDEX = "CREATE INDEX IF NOT EXISTS idx_poi_coordinates ON "
            + POI_TABLE + " (\"latitude\", \"longitude\")";
    private static final String CREATE_MIGRATION_TABLE = "CREATE TABLE IF NOT EXISTS poi_migration_stage ("
            + "element_type VARCHAR(16) NOT NULL, osm_id BIGINT NOT NULL, latitude DOUBLE PRECISION NOT NULL, "
            + "longitude DOUBLE PRECISION NOT NULL, waypoint_xml CLOB NOT NULL, imported_id BIGINT, "
            + "PRIMARY KEY (element_type, osm_id))";
    private static final String WAYPOINT_COLUMNS = "\"id\", \"latitude\", \"longitude\", \"elevation\", "
            + "\"time\", \"magvar\", \"geoidheight\", \"name\", \"cmt\", \"desc\", \"src\", "
            + "\"link\", \"sym\", \"type\", \"fix\", \"sat\", \"hdop\", \"vdop\", \"pdop\", "
            + "\"ageofdgpsdata\", \"dgpsid\"";
    private static final String INSERT_WAYPOINT = "INSERT INTO " + POI_TABLE + " ("
            + WAYPOINT_COLUMNS.substring(WAYPOINT_COLUMNS.indexOf(',') + 1) + ") VALUES ("
            + "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String UPDATE_WAYPOINT = "UPDATE " + POI_TABLE + " SET "
            + "\"latitude\" = ?, \"longitude\" = ?, \"elevation\" = ?, \"time\" = ?, "
            + "\"magvar\" = ?, \"geoidheight\" = ?, \"name\" = ?, \"cmt\" = ?, \"desc\" = ?, "
            + "\"src\" = ?, \"link\" = ?, \"sym\" = ?, \"type\" = ?, \"fix\" = ?, \"sat\" = ?, "
            + "\"hdop\" = ?, \"vdop\" = ?, \"pdop\" = ?, \"ageofdgpsdata\" = ?, \"dgpsid\" = ? "
            + "WHERE \"id\" = ?";
    private static final String LINK_ENCODING_VERSION = "v1";
    private static final String NULL_LINK_PART = "~";
    private static final java.util.Base64.Encoder LINK_ENCODER = java.util.Base64.getUrlEncoder().withoutPadding();
    private static final java.util.Base64.Decoder LINK_DECODER = java.util.Base64.getUrlDecoder();
    private static final Charset UTF_8 = StandardCharsets.UTF_8;
    private static final Pattern AGE_OF_DGPS_DATA_ELEMENT =
            Pattern.compile("<ageofdgpsdata>\\s*([^<]*)\\s*</ageofdgpsdata>");
    private static final Object DATA_SOURCE_LOCK = new Object();
    private static final CopyOnWriteArrayList<Consumer<ChangeEvent>> OBSERVERS = new CopyOnWriteArrayList<>();
    private static volatile Path databaseFile = Path.of("db", DATABASE_NAME);
    private static volatile HikariDataSource dataSource;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(PointOfInterest::shutdown, "poi-database-shutdown"));
    }

    /**
     * Keeps the abstract static repository from being instantiated while allowing subclassing if needed.
     */
    protected PointOfInterest() {
    }

    /**
     * Sets the H2 database file path and closes the current pool so its next use opens that file.
     * The path is the database base name, not a path to an {@code .mv.db} file.
     *
     * @param path database base path; relative paths are resolved against the working directory
     * @throws NullPointerException if {@code path} is null
     */
    public static void setDatabasePath(Path path) {
        Path normalizedPath = Objects.requireNonNull(path, "path").toAbsolutePath().normalize();
        synchronized (DATA_SOURCE_LOCK) {
            closeDataSource();
            databaseFile = normalizedPath;
        }
    }

    /**
     * Adds or replaces the cached waypoint at the POI's exact coordinates. OSM identifiers and tags are
     * not part of this repository schema; a nonblank {@code name} and optional {@code description} tag
     * are mapped to their GPX fields.
     *
     * @param poi source POI to cache
     * @return the stored record and its generated database identifier
     * @throws NullPointerException if {@code poi} is null
     * @throws RepositoryException if a database operation fails
     */
    public static Entry upsert(Poi poi) {
        return upsert(poi, null);
    }

    /**
     * Adds or replaces the cached waypoint at the POI's exact coordinates. A supplied waypoint must have
     * coordinates equal to the source POI; when omitted, a waypoint is made from the POI's coordinates,
     * name, and description.
     *
     * @param poi source POI to cache
     * @param waypoint complete GPX waypoint, or {@code null} to generate one from source tags
     * @return the stored record and its generated database identifier
     * @throws NullPointerException if {@code poi} is null
     * @throws IllegalArgumentException if waypoint coordinates differ from the source coordinates
     * @throws RepositoryException if a database operation fails
     */
    public static Entry upsert(Poi poi, WayPoint waypoint) {
        Objects.requireNonNull(poi, "poi");
        WayPoint storedWaypoint = waypoint == null ? createWaypoint(poi) : validateWaypoint(poi, waypoint);
        return upsertAtCoordinates(storedWaypoint);
    }

    /**
     * Inserts a new waypoint. Its database identifier is generated automatically.
     *
     * @param waypoint GPX waypoint to store
     * @return the inserted record and its generated identifier
     * @throws NullPointerException if {@code waypoint} is null
     * @throws RepositoryException if a database operation fails
     */
    public static Entry insert(WayPoint waypoint) {
        validateWaypoint(waypoint);
        Entry entry = executeTransaction("insert POI waypoint", connection ->
                new Entry(insertWaypoint(connection, waypoint), waypoint));
        notifyObservers(new ChangeEvent(ChangeType.UPSERT, entry));
        return entry;
    }

    /**
     * Replaces the waypoint fields for an existing generated identifier.
     *
     * @param id positive database record identifier
     * @param waypoint replacement waypoint
     * @return the updated record, or empty when no record has that identifier
     * @throws IllegalArgumentException if {@code id} is not positive
     * @throws NullPointerException if {@code waypoint} is null
     * @throws RepositoryException if a database operation fails
     */
    public static Optional<Entry> update(long id, WayPoint waypoint) {
        validateId(id);
        validateWaypoint(waypoint);
        Entry entry = executeTransaction("update POI waypoint " + id, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(UPDATE_WAYPOINT)) {
                bindWaypoint(statement, waypoint, 1);
                statement.setLong(21, id);
                if (statement.executeUpdate() == 0) return null;
            }
            return new Entry(id, waypoint);
        });
        if (entry == null) return Optional.empty();
        notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry));
        return Optional.of(entry);
    }

    /**
     * Finds a record by its database-generated identifier.
     *
     * @param id positive record identifier
     * @return the matching record, or empty when it does not exist
     * @throws IllegalArgumentException if {@code id} is not positive
     * @throws RepositoryException if a database operation fails
     */
    public static Optional<Entry> find(long id) {
        validateId(id);
        return executeRead("find POI " + id, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT " + WAYPOINT_COLUMNS + " FROM " + POI_TABLE + " WHERE \"id\" = ?")) {
                statement.setLong(1, id);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(entryFrom(result)) : Optional.empty();
                }
            }
        });
    }

    /**
     * Finds every record whose latitude and longitude exactly match the supplied coordinate pair.
     * Multiple records at the same coordinate are allowed and returned in generated-ID order.
     *
     * @param latitude latitude in WGS84 decimal degrees
     * @param longitude longitude in WGS84 decimal degrees
     * @return an immutable list of exact coordinate matches
     * @throws IllegalArgumentException if either coordinate is outside its valid range or not finite
     * @throws RepositoryException if a database operation fails
     */
    public static List<Entry> find(double latitude, double longitude) {
        validateCoordinates(latitude, longitude);
        return executeRead("find POIs at coordinates", connection -> selectEntries(connection,
                "SELECT " + WAYPOINT_COLUMNS + " FROM " + POI_TABLE
                        + " WHERE \"latitude\" = ? AND \"longitude\" = ? ORDER BY \"id\"", statement -> {
                    statement.setDouble(1, latitude);
                    statement.setDouble(2, longitude);
                }));
    }

    /**
     * Returns all stored waypoints sorted by generated identifier.
     *
     * @return an immutable snapshot of all stored POIs
     * @throws RepositoryException if a database operation fails
     */
    public static List<Entry> findAll() {
        return executeRead("list POIs", connection -> selectEntries(connection,
                "SELECT " + WAYPOINT_COLUMNS + " FROM " + POI_TABLE + " ORDER BY \"id\"", statement -> { }));
    }

    /**
     * Returns all POIs whose coordinates lie inclusively within a bounding box.
     *
     * @param bounds inclusive search bounds
     * @return an immutable list sorted by generated identifier
     * @throws NullPointerException if {@code bounds} is null
     * @throws RepositoryException if a database operation fails
     */
    public static List<Entry> findWithin(BoundingBox bounds) {
        Objects.requireNonNull(bounds, "bounds");
        return findWithin(bounds.north(), bounds.west(), bounds.south(), bounds.east());
    }

    /**
     * Searches an inclusive box described by its northwest and southeast corners. If the northwest
     * longitude is greater than the southeast longitude, the box crosses the antimeridian.
     *
     * @param northwestLatitude latitude of the northwest corner
     * @param northwestLongitude longitude of the northwest corner
     * @param southeastLatitude latitude of the southeast corner
     * @param southeastLongitude longitude of the southeast corner
     * @return an immutable list sorted by generated identifier
     * @throws IllegalArgumentException if a coordinate is invalid or the corners do not describe a box
     * @throws RepositoryException if a database operation fails
     */
    public static List<Entry> findWithin(double northwestLatitude, double northwestLongitude,
                                         double southeastLatitude, double southeastLongitude) {
        validateCoordinates(northwestLatitude, northwestLongitude);
        validateCoordinates(southeastLatitude, southeastLongitude);
        if (northwestLatitude < southeastLatitude) {
            throw new IllegalArgumentException("Northwest latitude must not be south of southeast latitude");
        }
        boolean crossesAntimeridian = northwestLongitude > southeastLongitude;
        String longitudeCondition = crossesAntimeridian
                ? "(\"longitude\" >= ? OR \"longitude\" <= ?)"
                : "\"longitude\" BETWEEN ? AND ?";
        return executeRead("search POIs within northwest/southeast bounds", connection -> selectEntries(connection,
                "SELECT " + WAYPOINT_COLUMNS + " FROM " + POI_TABLE
                        + " WHERE \"latitude\" BETWEEN ? AND ? AND " + longitudeCondition
                        + " ORDER BY \"id\"", statement -> {
                    statement.setDouble(1, southeastLatitude);
                    statement.setDouble(2, northwestLatitude);
                    statement.setDouble(3, northwestLongitude);
                    statement.setDouble(4, southeastLongitude);
                }));
    }

    /**
     * Returns the number of POIs currently stored.
     *
     * @return record count
     * @throws RepositoryException if a database operation fails
     */
    public static long count() {
        return executeRead("count POIs", connection -> {
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM " + POI_TABLE)) {
                if (!result.next()) throw new SQLException("POI count query returned no result");
                return result.getLong(1);
            }
        });
    }

    /**
     * Deletes a waypoint by its database-generated identifier, notifying observers only when a record existed.
     *
     * @param id positive database record identifier
     * @return {@code true} if a record was deleted
     * @throws IllegalArgumentException if {@code id} is not positive
     * @throws RepositoryException if a database operation fails
     */
    public static boolean delete(long id) {
        validateId(id);
        Entry deleted = executeTransaction("delete POI " + id, connection -> {
            Entry entry = find(connection, id);
            if (entry == null) return null;
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM " + POI_TABLE + " WHERE \"id\" = ?")) {
                statement.setLong(1, id);
                statement.executeUpdate();
            }
            return entry;
        });
        if (deleted == null) return false;
        notifyObservers(new ChangeEvent(ChangeType.DELETE, deleted));
        return true;
    }

    /**
     * Registers an observer for committed upsert and delete events. Registering the same observer more
     * than once has no effect.
     *
     * @param observer observer to register
     * @throws NullPointerException if {@code observer} is null
     */
    public static void addObserver(Consumer<ChangeEvent> observer) {
        OBSERVERS.addIfAbsent(Objects.requireNonNull(observer, "observer"));
    }

    /**
     * Removes a previously registered observer. Removing an observer that is not registered has no effect.
     *
     * @param observer observer to remove
     * @throws NullPointerException if {@code observer} is null
     */
    public static void removeObserver(Consumer<ChangeEvent> observer) {
        OBSERVERS.remove(Objects.requireNonNull(observer, "observer"));
    }

    /**
     * Closes the connection pool. A later repository call reopens the configured database file.
     */
    public static void shutdown() {
        synchronized (DATA_SOURCE_LOCK) {
            closeDataSource();
        }
    }

    /**
     * Creates the H2 connection pool and schema on first use, or reopens the pool after shutdown.
     *
     * @return the initialized pool
     * @throws RepositoryException if the database directory, pool, or schema cannot be initialized
     */
    private static HikariDataSource getDataSource() {
        synchronized (DATA_SOURCE_LOCK) {
            if (dataSource != null && !dataSource.isClosed()) return dataSource;
            HikariDataSource created = null;
            try {
                Path absolutePath = databaseFile.toAbsolutePath().normalize();
                Files.createDirectories(absolutePath.getParent());
                HikariConfig config = new HikariConfig();
                config.setJdbcUrl(JDBC_URL_PREFIX + absolutePath + JDBC_URL_OPTIONS);
                config.setUsername("sa");
                config.setPassword("");
                config.setMaximumPoolSize(10);
                config.setPoolName("PointOfInterestPool");
                created = new HikariDataSource(config);
                initializeSchema(created);
                dataSource = created;
                return created;
            } catch (Exception exception) {
                if (created != null) created.close();
                dataSource = null;
                throw new RepositoryException("Failed to initialize the POI database", exception);
            }
        }
    }

    /**
     * Creates the single-table schema, migrates any legacy waypoint XML, and drops other database tables.
     * Migration staging survives H2's implicit DDL commits, while importing rows and marking each staged
     * record complete share one transaction so a retry cannot duplicate migrated waypoints.
     *
     * @param source initialized Hikari data source
     * @throws SQLException if the schema cannot be created, validated, migrated, or cleaned up
     */
    private static void initializeSchema(HikariDataSource source) throws SQLException {
        try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
            if (tableExists(connection, "PUBLIC", "POI") && isLegacyPoiTable(connection)) {
                if (tableExists(connection, "PUBLIC", "POI_LEGACY")) {
                    throw new SQLException("Both legacy POI table names are present");
                }
                statement.execute("ALTER TABLE \"PUBLIC\".\"POI\" RENAME TO \"POI_LEGACY\"");
            }
            if (!tableExists(connection, "PUBLIC", "POI")) statement.execute(CREATE_POI_TABLE);
            if (!hasExpectedPoiColumns(connection)) {
                throw new SQLException("The POI table does not match the GPX waypoint schema");
            }
            if (tableExists(connection, "PUBLIC", "POI_LEGACY")
                    || tableExists(connection, "PUBLIC", "POI_MIGRATION_STAGE")) {
                statement.execute(CREATE_MIGRATION_TABLE);
                stageLegacyWaypoints(connection);
                migrateStagedWaypoints(connection);
            }
            dropOtherTables(connection);
            statement.execute(CREATE_COORDINATE_INDEX);
        }
    }

    /**
     * Checks whether a table exists using its schema and case-insensitive database name.
     *
     * @param connection active database connection
     * @param schema schema name
     * @param table table name
     * @return whether the table exists
     * @throws SQLException if metadata cannot be read
     */
    private static boolean tableExists(Connection connection, String schema, String table) throws SQLException {
        try (ResultSet tables = connection.getMetaData().getTables(null, schema, "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                if (schema.equalsIgnoreCase(tables.getString("TABLE_SCHEM"))
                        && table.equalsIgnoreCase(tables.getString("TABLE_NAME"))) return true;
            }
        }
        return false;
    }

    /**
     * Determines whether the current {@code poi} table uses the previous OSM-and-XML schema.
     *
     * @param connection active database connection
     * @return true when the legacy identity and serialized waypoint columns are present
     * @throws SQLException if table metadata cannot be read
     */
    private static boolean isLegacyPoiTable(Connection connection) throws SQLException {
        List<String> columns = columnNames(connection, "PUBLIC", "POI");
        return columns.contains("ELEMENT_TYPE") && columns.contains("OSM_ID")
                && columns.contains("WAYPOINT_XML");
    }

    /**
     * Confirms that the repository table has exactly the columns in the requested waypoint schema.
     *
     * @param connection active database connection
     * @return true when the column names exactly match the schema
     * @throws SQLException if table metadata cannot be read
     */
    private static boolean hasExpectedPoiColumns(Connection connection) throws SQLException {
        if (!tableExists(connection, "PUBLIC", "POI")) return false;
        List<String> actual = columnNames(connection, "PUBLIC", "POI");
        List<String> expected = List.of("ID", "LATITUDE", "LONGITUDE", "ELEVATION", "TIME", "MAGVAR",
                "GEOIDHEIGHT", "NAME", "CMT", "DESC", "SRC", "LINK", "SYM", "TYPE", "FIX", "SAT",
                "HDOP", "VDOP", "PDOP", "AGEOFDGPSDATA", "DGPSID");
        return actual.size() == expected.size() && actual.containsAll(expected);
    }

    /**
     * Returns uppercase column names for a table.
     *
     * @param connection active database connection
     * @param schema schema name
     * @param table table name
     * @return immutable list of normalized column names
     * @throws SQLException if table metadata cannot be read
     */
    private static List<String> columnNames(Connection connection, String schema, String table) throws SQLException {
        List<String> names = new ArrayList<>();
        try (ResultSet columns = connection.getMetaData().getColumns(null, schema, "%", "%")) {
            while (columns.next()) {
                if (schema.equalsIgnoreCase(columns.getString("TABLE_SCHEM"))
                        && table.equalsIgnoreCase(columns.getString("TABLE_NAME"))) {
                    names.add(columns.getString("COLUMN_NAME").toUpperCase(java.util.Locale.ROOT));
                }
            }
        }
        return List.copyOf(names);
    }

    /**
     * Refreshes unimported staged rows from the legacy table before migration is retried.
     *
     * @param connection active database connection
     * @throws SQLException if staging cannot be completed
     */
    private static void stageLegacyWaypoints(Connection connection) throws SQLException {
        if (!tableExists(connection, "PUBLIC", "POI_LEGACY")) return;
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM poi_migration_stage WHERE imported_id IS NULL");
            statement.executeUpdate("INSERT INTO poi_migration_stage "
                    + "(element_type, osm_id, latitude, longitude, waypoint_xml) "
                    + "SELECT old.element_type, old.osm_id, old.latitude, old.longitude, old.waypoint_xml "
                    + "FROM poi_legacy old");
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            rollback(connection, exception);
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /**
     * Imports every unprocessed staged waypoint and records its generated ID in the same transaction.
     *
     * @param connection active database connection
     * @throws SQLException if an import cannot be completed
     */
    private static void migrateStagedWaypoints(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try {
            List<MigrationRow> rows = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT element_type, osm_id, latitude, longitude, "
                         + "waypoint_xml FROM poi_migration_stage WHERE imported_id IS NULL "
                         + "ORDER BY element_type, osm_id")) {
                while (result.next()) rows.add(new MigrationRow(result.getString("element_type"),
                        result.getLong("osm_id"), result.getDouble("latitude"), result.getDouble("longitude"),
                        result.getString("waypoint_xml")));
            }
            for (MigrationRow row : rows) {
                WayPoint waypoint = deserializeWaypoint(row.waypointXml(), row.latitude(), row.longitude());
                long generatedId = insertWaypoint(connection, waypoint);
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE poi_migration_stage SET imported_id = ? WHERE element_type = ? AND osm_id = ?")) {
                    statement.setLong(1, generatedId);
                    statement.setString(2, row.type());
                    statement.setLong(3, row.osmId());
                    if (statement.executeUpdate() != 1) throw new SQLException("Staged POI disappeared during import");
                }
            }
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            rollback(connection, exception);
            if (exception instanceof SQLException sqlException) throw sqlException;
            throw new SQLException("Failed to migrate legacy POI waypoints", exception);
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /**
     * Rolls back a migration transaction and preserves rollback failures as suppressed exceptions.
     *
     * @param connection active database connection
     * @param failure failure which caused the rollback
     * @throws SQLException if rollback itself fails
     */
    private static void rollback(Connection connection, Throwable failure) throws SQLException {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
            throw rollbackFailure;
        }
    }

    /**
     * Drops every user table except the final POI table, including staging and obsolete tag tables.
     *
     * @param connection active database connection
     * @throws SQLException if metadata cannot be read or a table cannot be dropped
     */
    private static void dropOtherTables(Connection connection) throws SQLException {
        List<String[]> tables = new ArrayList<>();
        try (ResultSet result = connection.getMetaData().getTables(null, null, "%", new String[]{"TABLE"})) {
            while (result.next()) {
                String schema = result.getString("TABLE_SCHEM");
                String name = result.getString("TABLE_NAME");
                if (schema == null || schema.equalsIgnoreCase("INFORMATION_SCHEMA")) continue;
                if (schema.equalsIgnoreCase("PUBLIC") && name.equalsIgnoreCase("POI")) continue;
                tables.add(new String[]{schema, name});
            }
        }
        try (Statement statement = connection.createStatement()) {
            for (String[] table : tables) {
                statement.execute("DROP TABLE IF EXISTS " + quoteIdentifier(table[0]) + "."
                        + quoteIdentifier(table[1]) + " CASCADE");
            }
        }
    }

    /**
     * Quotes a database metadata identifier by escaping embedded quote characters.
     *
     * @param identifier database identifier
     * @return safely quoted identifier
     */
    private static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    /**
     * Closes and clears the current data source while the caller holds {@link #DATA_SOURCE_LOCK}.
     */
    private static void closeDataSource() {
        if (dataSource != null) {
            dataSource.close();
            dataSource = null;
        }
    }

    /**
     * Obtains a pooled JDBC connection.
     *
     * @return open connection from the configured pool
     * @throws RepositoryException if a connection cannot be obtained
     */
    private static Connection getConnection() {
        try {
            return getDataSource().getConnection();
        } catch (SQLException exception) {
            throw new RepositoryException("Failed to obtain a POI database connection", exception);
        }
    }

    /**
     * Executes a read operation and converts SQL failures into a repository exception.
     *
     * @param operation human-readable operation description
     * @param task JDBC work to perform
     * @param <T> result type
     * @return result from the operation
     * @throws RepositoryException if the operation fails
     */
    private static <T> T executeRead(String operation, SqlTask<T> task) {
        try (Connection connection = getConnection()) {
            return task.execute(connection);
        } catch (SQLException exception) {
            throw new RepositoryException("Failed to " + operation, exception);
        }
    }

    /**
     * Executes a database operation in a transaction and rolls it back if its work or commit fails.
     *
     * @param operation human-readable operation description
     * @param task transactional JDBC work
     * @param <T> result type
     * @return result from the committed operation
     * @throws RepositoryException if the operation or transaction fails
     */
    private static <T> T executeTransaction(String operation, SqlTask<T> task) {
        try (Connection connection = getConnection()) {
            connection.setAutoCommit(false);
            try {
                T result = task.execute(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                if (exception instanceof RuntimeException runtimeException) throw runtimeException;
                throw new RepositoryException("Failed to " + operation, exception);
            }
        } catch (SQLException exception) {
            throw new RepositoryException("Failed to " + operation, exception);
        }
    }

    /**
     * Adds or replaces the cached waypoint at an exact coordinate pair.
     *
     * @param waypoint waypoint to write
     * @return stored record
     */
    private static Entry upsertAtCoordinates(WayPoint waypoint) {
        Entry entry = executeTransaction("upsert POI waypoint by coordinates", connection -> {
            long id;
            try (PreparedStatement statement = connection.prepareStatement("SELECT \"id\" FROM " + POI_TABLE
                    + " WHERE \"latitude\" = ? AND \"longitude\" = ? ORDER BY \"id\" FETCH FIRST ROW ONLY")) {
                statement.setDouble(1, waypoint.getLatitude().doubleValue());
                statement.setDouble(2, waypoint.getLongitude().doubleValue());
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) return new Entry(insertWaypoint(connection, waypoint), waypoint);
                    id = result.getLong(1);
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(UPDATE_WAYPOINT)) {
                bindWaypoint(statement, waypoint, 1);
                statement.setLong(21, id);
                statement.executeUpdate();
            }
            return new Entry(id, waypoint);
        });
        notifyObservers(new ChangeEvent(ChangeType.UPSERT, entry));
        return entry;
    }

    /**
     * Finds one record using an existing transaction connection.
     *
     * @param connection active database connection
     * @param id record identifier
     * @return the entry or {@code null} if absent
     * @throws SQLException if the query fails
     */
    private static Entry find(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT " + WAYPOINT_COLUMNS + " FROM " + POI_TABLE + " WHERE \"id\" = ?")) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? entryFrom(result) : null;
            }
        }
    }

    /**
     * Materializes an immutable list from a waypoint query.
     *
     * @param connection active database connection
     * @param sql SQL query selecting all waypoint columns
     * @param binder parameter binder
     * @return immutable result list
     * @throws SQLException if the query or binding fails
     */
    private static List<Entry> selectEntries(Connection connection, String sql, StatementBinder binder)
            throws SQLException {
        List<Entry> entries = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) entries.add(entryFrom(result));
            }
        }
        return List.copyOf(entries);
    }

    /**
     * Reconstructs a GPX waypoint from one table row.
     *
     * @param result positioned result row
     * @return materialized waypoint entry
     * @throws SQLException if a database value cannot be read
     * @throws RepositoryException if the encoded link field is malformed
     */
    private static Entry entryFrom(ResultSet result) throws SQLException {
        WayPoint.Builder waypoint = WayPoint.builder()
                .lat(result.getDouble("latitude"))
                .lon(result.getDouble("longitude"));
        setIfPresent(result, "elevation", waypoint::ele);
        OffsetDateTime time = result.getObject("time", OffsetDateTime.class);
        if (time != null) waypoint.time(time.toInstant());
        setIfPresent(result, "magvar", waypoint::magvar);
        setIfPresent(result, "geoidheight", waypoint::geoidheight);
        setIfPresent(result.getString("name"), waypoint::name);
        setIfPresent(result.getString("cmt"), waypoint::cmt);
        setIfPresent(result.getString("desc"), waypoint::desc);
        setIfPresent(result.getString("src"), waypoint::src);
        String encodedLinks = result.getString("link");
        if (encodedLinks != null) decodeLinks(encodedLinks).forEach(waypoint::addLink);
        setIfPresent(result.getString("sym"), waypoint::sym);
        setIfPresent(result.getString("type"), waypoint::type);
        setIfPresent(result.getString("fix"), waypoint::fix);
        Integer satellites = nullableInteger(result, "sat");
        if (satellites != null) waypoint.sat(satellites);
        setIfPresent(result, "hdop", waypoint::hdop);
        setIfPresent(result, "vdop", waypoint::vdop);
        setIfPresent(result, "pdop", waypoint::pdop);
        BigDecimal age = result.getBigDecimal("ageofdgpsdata");
        if (age != null) waypoint.ageofdgpsdata(durationFromDecimal(age.stripTrailingZeros().toPlainString()));
        Integer dgpsId = nullableInteger(result, "dgpsid");
        if (dgpsId != null) waypoint.dgpsid(dgpsId);
        return new Entry(result.getLong("id"), waypoint.build());
    }

    /**
     * Applies a nullable numeric column to a waypoint builder only when the SQL value is present.
     *
     * @param result positioned result row
     * @param column numeric column name
     * @param setter waypoint builder setter
     * @throws SQLException if the column cannot be read
     */
    private static void setIfPresent(ResultSet result, String column, java.util.function.DoubleConsumer setter)
            throws SQLException {
        double value = result.getDouble(column);
        if (!result.wasNull()) setter.accept(value);
    }

    /**
     * Applies a nullable string value to a waypoint builder.
     *
     * @param value database text
     * @param setter waypoint builder setter
     */
    private static void setIfPresent(String value, Consumer<String> setter) {
        if (value != null) setter.accept(value);
    }

    /**
     * Reads an optional integer from a SQL column.
     *
     * @param result positioned result row
     * @param column column name
     * @return integer value or null
     * @throws SQLException if the column cannot be read
     */
    private static Integer nullableInteger(ResultSet result, String column) throws SQLException {
        int value = result.getInt(column);
        return result.wasNull() ? null : value;
    }

    /**
     * Inserts all standard GPX waypoint fields and obtains the database-generated ID.
     *
     * @param connection active database connection
     * @param waypoint waypoint to insert
     * @return generated identifier
     * @throws SQLException if insertion or generated-key retrieval fails
     */
    private static long insertWaypoint(Connection connection, WayPoint waypoint) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT_WAYPOINT,
                Statement.RETURN_GENERATED_KEYS)) {
            bindWaypoint(statement, waypoint, 1);
            if (statement.executeUpdate() != 1) throw new SQLException("POI waypoint insert did not create one row");
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("POI waypoint insert returned no generated ID");
                return keys.getLong(1);
            }
        }
    }

    /**
     * Binds the 20 non-ID waypoint fields in schema order.
     *
     * @param statement prepared insert or update statement
     * @param waypoint waypoint values
     * @param firstIndex JDBC index of the latitude column
     * @throws SQLException if a field cannot be bound
     */
    private static void bindWaypoint(PreparedStatement statement, WayPoint waypoint, int firstIndex)
            throws SQLException {
        int index = firstIndex;
        statement.setDouble(index++, waypoint.getLatitude().doubleValue());
        statement.setDouble(index++, waypoint.getLongitude().doubleValue());
        bindNullableNumber(statement, index++, waypoint.getElevation().orElse(null), Types.DOUBLE);
        OffsetDateTime time = waypoint.getTime().map(value -> OffsetDateTime.ofInstant(value, ZoneOffset.UTC))
                .orElse(null);
        if (time == null) statement.setNull(index++, Types.TIMESTAMP_WITH_TIMEZONE);
        else statement.setObject(index++, time, Types.TIMESTAMP_WITH_TIMEZONE);
        bindNullableNumber(statement, index++, waypoint.getMagneticVariation().orElse(null), Types.DOUBLE);
        bindNullableNumber(statement, index++, waypoint.getGeoidHeight().orElse(null), Types.DOUBLE);
        bindNullableString(statement, index++, waypoint.getName().orElse(null));
        bindNullableString(statement, index++, waypoint.getComment().orElse(null));
        bindNullableString(statement, index++, waypoint.getDescription().orElse(null));
        bindNullableString(statement, index++, waypoint.getSource().orElse(null));
        List<Link> links = waypoint.getLinks();
        bindNullableString(statement, index++, links.isEmpty() ? null : encodeLinks(links));
        bindNullableString(statement, index++, waypoint.getSymbol().orElse(null));
        bindNullableString(statement, index++, waypoint.getType().orElse(null));
        bindNullableString(statement, index++, waypoint.getFix().map(value -> value.getValue()).orElse(null));
        bindNullableNumber(statement, index++, waypoint.getSat().orElse(null), Types.INTEGER);
        bindNullableNumber(statement, index++, waypoint.getHdop().orElse(null), Types.DOUBLE);
        bindNullableNumber(statement, index++, waypoint.getVdop().orElse(null), Types.DOUBLE);
        bindNullableNumber(statement, index++, waypoint.getPdop().orElse(null), Types.DOUBLE);
        Duration age = waypoint.getAgeOfGPSData().orElse(null);
        if (age == null) statement.setNull(index++, Types.DECIMAL);
        else statement.setBigDecimal(index++, durationAsBigDecimal(age));
        bindNullableNumber(statement, index, waypoint.getDGPSID().orElse(null), Types.INTEGER);
    }

    /**
     * Binds an optional numeric value using the requested SQL type for nulls.
     *
     * @param statement prepared statement
     * @param index one-based statement parameter index
     * @param value numeric value or null
     * @param sqlType JDBC type for a null value
     * @throws SQLException if the parameter cannot be bound
     */
    private static void bindNullableNumber(PreparedStatement statement, int index, Number value, int sqlType)
            throws SQLException {
        if (value == null) statement.setNull(index, sqlType);
        else if (sqlType == Types.INTEGER) statement.setInt(index, value.intValue());
        else statement.setDouble(index, value.doubleValue());
    }

    /**
     * Binds nullable text while preserving an empty string as a distinct value.
     *
     * @param statement prepared statement
     * @param index one-based statement parameter index
     * @param value text or null
     * @throws SQLException if the parameter cannot be bound
     */
    private static void bindNullableString(PreparedStatement statement, int index, String value) throws SQLException {
        if (value == null) statement.setNull(index, Types.CLOB);
        else statement.setString(index, value);
    }

    /**
     * Encodes all links into one versioned string column using Base64 URL-safe fields.
     *
     * @param links waypoint links
     * @return encoded link collection
     */
    private static String encodeLinks(List<Link> links) {
        StringBuilder encoded = new StringBuilder(LINK_ENCODING_VERSION);
        for (Link link : links) {
            encoded.append('\n').append(encodeLinkPart(link.getHref().toString())).append('.')
                    .append(encodeOptionalLinkPart(link.getText())).append('.')
                    .append(encodeOptionalLinkPart(link.getType()));
        }
        return encoded.toString();
    }

    /**
     * Encodes one non-null link field as unpadded Base64 URL-safe UTF-8.
     *
     * @param value link field
     * @return encoded field
     */
    private static String encodeLinkPart(String value) {
        return LINK_ENCODER.encodeToString(value.getBytes(UTF_8));
    }

    /**
     * Encodes an optional link field, reserving a marker for null distinct from the empty string.
     *
     * @param value optional link value
     * @return encoded value or null marker
     */
    private static String encodeOptionalLinkPart(Optional<String> value) {
        return value.map(PointOfInterest::encodeLinkPart).orElse(NULL_LINK_PART);
    }

    /**
     * Decodes the versioned single-column link collection.
     *
     * @param encoded encoded link column
     * @return decoded immutable links
     * @throws RepositoryException if the encoding is invalid
     */
    private static List<Link> decodeLinks(String encoded) {
        try {
            String[] lines = encoded.split("\\n", -1);
            if (!lines[0].equals(LINK_ENCODING_VERSION)) throw new IllegalArgumentException("Unknown link encoding");
            List<Link> links = new ArrayList<>();
            for (int line = 1; line < lines.length; line++) {
                String[] parts = lines[line].split("\\.", -1);
                if (parts.length != 3) throw new IllegalArgumentException("Malformed link encoding");
                String href = decodeLinkPart(parts[0]);
                String text = decodeOptionalLinkPart(parts[1]);
                String type = decodeOptionalLinkPart(parts[2]);
                links.add(Link.of(href, text, type));
            }
            return List.copyOf(links);
        } catch (RuntimeException exception) {
            throw new RepositoryException("Failed to decode POI waypoint links", exception);
        }
    }

    /**
     * Decodes a non-null Base64 URL-safe UTF-8 field.
     *
     * @param encoded encoded field
     * @return decoded text
     */
    private static String decodeLinkPart(String encoded) {
        return new String(LINK_DECODER.decode(encoded), UTF_8);
    }

    /**
     * Decodes an optional link field using the reserved null marker.
     *
     * @param encoded encoded field or null marker
     * @return decoded text, or null
     */
    private static String decodeOptionalLinkPart(String encoded) {
        return encoded.equals(NULL_LINK_PART) ? null : decodeLinkPart(encoded);
    }

    /**
     * Converts a duration into exact decimal seconds at GPX nanosecond precision.
     *
     * @param duration duration to convert
     * @return decimal seconds
     */
    private static BigDecimal durationAsBigDecimal(Duration duration) {
        return BigDecimal.valueOf(duration.getSeconds()).add(BigDecimal.valueOf(duration.getNano(), 9));
    }

    /**
     * Validates a waypoint and its coordinate ranges before database access.
     *
     * @param waypoint waypoint to validate
     * @throws NullPointerException if waypoint is null
     * @throws IllegalArgumentException if either coordinate is invalid
     */
    private static void validateWaypoint(WayPoint waypoint) {
        Objects.requireNonNull(waypoint, "waypoint");
        validateCoordinates(waypoint.getLatitude().doubleValue(), waypoint.getLongitude().doubleValue());
    }

    /**
     * Validates database record IDs.
     *
     * @param id record identifier
     * @throws IllegalArgumentException if the identifier is not positive
     */
    private static void validateId(long id) {
        if (id <= 0) throw new IllegalArgumentException("POI ID must be positive");
    }

    /**
     * Validates finite WGS84 decimal-degree coordinates.
     *
     * @param latitude latitude value
     * @param longitude longitude value
     * @throws IllegalArgumentException if either coordinate is outside its valid range
     */
    private static void validateCoordinates(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Invalid POI coordinates");
        }
    }

    /**
     * Creates a basic GPX waypoint from the POI coordinates and common name/description tags.
     *
     * @param poi source POI
     * @return generated waypoint
     */
    private static WayPoint createWaypoint(Poi poi) {
        WayPoint.Builder builder = WayPoint.builder().lat(poi.latitude()).lon(poi.longitude());
        String name = poi.tags().get("name");
        if (name != null) builder.name(name);
        String description = poi.tags().get("description");
        if (description != null) builder.desc(description);
        return builder.build();
    }

    /**
     * Verifies that a supplied waypoint refers to the same point as its POI.
     *
     * @param poi POI record
     * @param waypoint supplied GPX waypoint
     * @return supplied waypoint after validation
     * @throws NullPointerException if {@code waypoint} is null
     * @throws IllegalArgumentException if waypoint coordinates differ from the POI
     */
    private static WayPoint validateWaypoint(Poi poi, WayPoint waypoint) {
        Objects.requireNonNull(waypoint, "waypoint");
        if (Double.compare(waypoint.getLatitude().doubleValue(), poi.latitude()) != 0
                || Double.compare(waypoint.getLongitude().doubleValue(), poi.longitude()) != 0) {
            throw new IllegalArgumentException("Waypoint coordinates must match the POI");
        }
        return waypoint;
    }


    /**
     * Parses a stored single-waypoint GPX document and reapplies authoritative database coordinates.
     *
     * @param xml serialized GPX document
     * @param latitude authoritative POI latitude
     * @param longitude authoritative POI longitude
     * @return restored waypoint
     * @throws RepositoryException if the XML is malformed or contains no waypoint
     */
    private static WayPoint deserializeWaypoint(String xml, double latitude, double longitude) {
        try {
            Matcher ageMatcher = AGE_OF_DGPS_DATA_ELEMENT.matcher(xml);
            Duration age = ageMatcher.find() ? durationFromDecimal(ageMatcher.group(1)) : null;
            String jpxXml = age == null ? xml : ageMatcher.replaceFirst("");
            List<WayPoint> waypoints = GPX.Reader.DEFAULT.fromString(jpxXml).getWayPoints();
            if (waypoints.size() != 1) throw new IllegalStateException("Stored GPX must contain one waypoint");
            WayPoint.Builder builder = waypoints.getFirst().toBuilder().lat(latitude).lon(longitude);
            if (age != null) builder.ageofdgpsdata(age);
            return builder.build();
        } catch (RuntimeException exception) {
            throw new RepositoryException("Failed to read stored GPX waypoint", exception);
        }
    }

    /**
     * Converts GPX decimal seconds to the nanosecond precision supported by {@link Duration}.
     *
     * @param value decimal seconds from the GPX waypoint
     * @return parsed duration
     * @throws NumberFormatException if the value is not a valid decimal duration
     * @throws ArithmeticException if the value exceeds the range supported by {@link Duration}
     */
    private static Duration durationFromDecimal(String value) {
        BigDecimal decimalSeconds = new BigDecimal(value);
        BigDecimal wholeSeconds = decimalSeconds.setScale(0, RoundingMode.DOWN);
        long seconds = wholeSeconds.longValueExact();
        long nanoseconds = decimalSeconds.subtract(wholeSeconds).movePointRight(9).longValueExact();
        return Duration.ofSeconds(seconds, nanoseconds);
    }

    /**
     * Notifies current observers after a transaction has committed without allowing observer failures
     * to affect the already committed database change.
     *
     * @param event committed repository change
     */
    private static void notifyObservers(ChangeEvent event) {
        for (Consumer<ChangeEvent> observer : OBSERVERS) {
            try {
                observer.accept(event);
            } catch (RuntimeException exception) {
                Log.error("POI observer failed after " + event.type() + " for record " + event.entry().id(),
                        exception);
            }
        }
    }

    /**
     * A materialized waypoint and its database-generated identifier.
     *
     * @param id database-generated record identifier
     * @param waypoint standard GPX waypoint fields supported by the repository schema
     */
    public record Entry(long id, WayPoint waypoint) {
        /**
         * Validates that the identifier and waypoint are valid.
         *
         * @throws IllegalArgumentException if the ID is not positive
         * @throws NullPointerException if the waypoint is null
         */
        public Entry {
            validateId(id);
            Objects.requireNonNull(waypoint, "waypoint");
        }
    }

    /** Repository change categories emitted after commit. */
    public enum ChangeType {
        /** A waypoint was inserted or replaced by coordinate upsert. */
        UPSERT,
        /** A waypoint was updated by its database-generated identifier. */
        UPDATE,
        /** A POI was deleted. */
        DELETE
    }

    /**
     * A committed POI change delivered to repository observers.
     *
     * @param type change category
     * @param entry POI state associated with the change
     */
    public record ChangeEvent(ChangeType type, Entry entry) {
        /**
         * Validates that the event has a type and associated POI state.
         *
         * @throws NullPointerException if either value is null
         */
        public ChangeEvent {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(entry, "entry");
        }
    }

    /**
     * Failure raised when a POI repository operation cannot complete.
     */
    public static final class RepositoryException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        /**
         * Creates an exception describing a failed repository operation.
         *
         * @param message failure description
         * @param cause underlying failure
         */
        public RepositoryException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Legacy OSM identifiers and waypoint XML copied into durable migration staging.
     *
     * @param type OSM element type
     * @param osmId OSM identifier
     * @param latitude latitude in degrees
     * @param longitude longitude in degrees
     * @param waypointXml serialized GPX waypoint document
     */
    private record MigrationRow(String type, long osmId, double latitude, double longitude, String waypointXml) { }

    /**
     * A small checked-exception callback used for SQL work.
     */
    @FunctionalInterface
    private interface SqlTask<T> {
        /**
         * Performs SQL work on an active connection.
         *
         * @param connection active connection
         * @return result of the SQL work
         * @throws SQLException if JDBC work fails
         */
        T execute(Connection connection) throws SQLException;
    }

    /**
     * A prepared-statement parameter binding callback.
     */
    @FunctionalInterface
    private interface StatementBinder {
        /**
         * Binds parameters on a prepared statement.
         *
         * @param statement prepared statement
         * @throws SQLException if a parameter cannot be bound
         */
        void bind(PreparedStatement statement) throws SQLException;
    }
}