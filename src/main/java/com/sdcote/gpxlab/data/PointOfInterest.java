package com.sdcote.gpxlab.data;

import com.sdcote.gpxlab.DedupPointsService;
import com.sdcote.gpxlab.poi.BoundingBox;
import com.sdcote.gpxlab.poi.Poi;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import coyote.commons.log.Log;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.Length;
import io.jenetics.jpx.WayPoint;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Static repository for GPX 1.1 waypoints stored in an embedded H2 database. Each waypoint has a
 * database-generated ID and one row containing coordinates, elevation, name, comment, description, source,
 * and symbol. The file database defaults to {@code ./db/PointOfInterest}.
 */
public abstract class PointOfInterest {
    private static final String DATABASE_NAME = "PointOfInterest";
    private static final String JDBC_URL_PREFIX = "jdbc:h2:file:";
    private static final String JDBC_URL_OPTIONS = ";AUTO_SERVER=TRUE";
    private static final String POI_TABLE = "poi";
    private static final String COLLECTION_TABLE = "poi_repository_collections";
    private static final String TAG_TABLE = "poi_repository_tags";
    private static final String COLLECTION_MEMBERSHIP_TABLE = "poi_repository_collection_membership";
    private static final String TAG_MEMBERSHIP_TABLE = "poi_repository_tag_membership";
    private static final String TAG_WILDCARD_CHARACTERS = "*?";
    private static final Map<String, String> LEGACY_COLUMN_RENAMES = Map.of(
            "CMT", "COMMENT", "DESC", "DESCRIPTION", "SRC", "SOURCE", "SYM", "SYMBOL");
    private static final List<String> REMOVED_WAYPOINT_COLUMNS = List.of("TIME", "MAGVAR", "GEOIDHEIGHT", "LINK",
            "TYPE", "FIX", "SAT", "HDOP", "VDOP", "PDOP", "AGEOFDGPSDATA", "DGPSID");
    private static final Set<String> RECOGNIZED_POI_COLUMNS = Set.of("ID", "LATITUDE", "LONGITUDE", "ELEVATION",
            "NAME", "CMT", "DESC", "SRC", "SYM", "COMMENT", "DESCRIPTION", "SOURCE", "SYMBOL", "TIME",
            "MAGVAR", "GEOIDHEIGHT", "LINK", "TYPE", "FIX", "SAT", "HDOP", "VDOP", "PDOP",
            "AGEOFDGPSDATA", "DGPSID", "REGION", "CREATED_AT", "MODIFIED_AT");
    private static final String CREATE_POI_TABLE = "CREATE TABLE IF NOT EXISTS " + POI_TABLE + " ("
            + "\"id\" BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, "
            + "\"latitude\" DOUBLE PRECISION NOT NULL CHECK (\"latitude\" BETWEEN -90 AND 90), "
            + "\"longitude\" DOUBLE PRECISION NOT NULL CHECK (\"longitude\" BETWEEN -180 AND 180), "
            + "\"elevation\" DOUBLE PRECISION, \"name\" CLOB, \"comment\" CLOB, "
            + "\"description\" CLOB, \"source\" CLOB, \"symbol\" CLOB, \"region\" CLOB, "
            + "\"created_at\" TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP, "
            + "\"modified_at\" TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP)";
    private static final String CREATE_COORDINATE_INDEX =
            "CREATE INDEX IF NOT EXISTS idx_poi_repository_coordinates ON "
                    + POI_TABLE + " (\"latitude\", \"longitude\")";
    private static final String CREATE_COLLECTION_TABLE = "CREATE TABLE IF NOT EXISTS " + COLLECTION_TABLE + " ("
            + "collection_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, "
            + "name VARCHAR(512) NOT NULL UNIQUE, description CLOB)";
    private static final String CREATE_TAG_TABLE = "CREATE TABLE IF NOT EXISTS " + TAG_TABLE + " ("
            + "tag_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, name VARCHAR(512) NOT NULL UNIQUE)";
    private static final String CREATE_COLLECTION_MEMBERSHIP_TABLE = "CREATE TABLE IF NOT EXISTS "
            + COLLECTION_MEMBERSHIP_TABLE + " (poi_id BIGINT NOT NULL, collection_id BIGINT NOT NULL, "
            + "PRIMARY KEY (poi_id, collection_id), FOREIGN KEY (poi_id) REFERENCES " + POI_TABLE
            + " (\"id\") ON DELETE CASCADE, FOREIGN KEY (collection_id) REFERENCES " + COLLECTION_TABLE
            + " (collection_id) ON DELETE CASCADE)";
    private static final String CREATE_TAG_MEMBERSHIP_TABLE = "CREATE TABLE IF NOT EXISTS "
            + TAG_MEMBERSHIP_TABLE + " (poi_id BIGINT NOT NULL, tag_id BIGINT NOT NULL, "
            + "PRIMARY KEY (poi_id, tag_id), FOREIGN KEY (poi_id) REFERENCES " + POI_TABLE
            + " (\"id\") ON DELETE CASCADE, FOREIGN KEY (tag_id) REFERENCES " + TAG_TABLE
            + " (tag_id) ON DELETE CASCADE)";
    private static final String CREATE_MIGRATION_TABLE = "CREATE TABLE IF NOT EXISTS poi_migration_stage ("
            + "element_type VARCHAR(16) NOT NULL, osm_id BIGINT NOT NULL, latitude DOUBLE PRECISION NOT NULL, "
            + "longitude DOUBLE PRECISION NOT NULL, waypoint_xml CLOB NOT NULL, imported_id BIGINT, "
            + "PRIMARY KEY (element_type, osm_id))";
    private static final String WAYPOINT_COLUMNS = "\"id\", \"latitude\", \"longitude\", \"elevation\", "
            + "\"name\", \"comment\", \"description\", \"source\", \"symbol\"";
    private static final String ENTRY_COLUMNS = WAYPOINT_COLUMNS + ", \"region\", \"created_at\", \"modified_at\"";
    private static final String INSERT_WAYPOINT = "INSERT INTO " + POI_TABLE + " ("
            + WAYPOINT_COLUMNS.substring(WAYPOINT_COLUMNS.indexOf(',') + 1) + ", \"region\") VALUES ("
            + "?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String UPDATE_WAYPOINT = "UPDATE " + POI_TABLE + " SET "
            + "\"latitude\" = ?, \"longitude\" = ?, \"elevation\" = ?, \"name\" = ?, "
            + "\"comment\" = ?, \"description\" = ?, \"source\" = ?, \"symbol\" = ?, "
            + "\"modified_at\" = CURRENT_TIMESTAMP "
            + "WHERE \"id\" = ?";
    private static final Pattern AGE_OF_DGPS_DATA_ELEMENT =
            Pattern.compile("<ageofdgpsdata>\\s*[^<]*\\s*</ageofdgpsdata>");
    private static final Object DATA_SOURCE_LOCK = new Object();
    private static final Object TAG_CATALOG_LOCK = new Object();
    private static final CopyOnWriteArrayList<Consumer<ChangeEvent>> OBSERVERS = new CopyOnWriteArrayList<>();
    private static volatile Path databaseFile = Path.of("db", DATABASE_NAME);
    private static boolean autoServerEnabled = true;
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
        setDatabasePath(path, true);
    }

    /**
     * Sets the H2 database file path and closes the current pool so its next use opens that file.
     * This package-private overload lets repository tests use an isolated embedded database without
     * starting an H2 auto-server for every test.
     *
     * @param path database base path; relative paths are resolved against the working directory
     * @param useAutoServer whether H2 should enable automatic server mode for multi-process access
     * @throws NullPointerException if {@code path} is null
     */
    static void setDatabasePath(Path path, boolean useAutoServer) {
        Path normalizedPath = Objects.requireNonNull(path, "path").toAbsolutePath().normalize();
        synchronized (DATA_SOURCE_LOCK) {
            closeDataSource();
            databaseFile = normalizedPath;
            autoServerEnabled = useAutoServer;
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
        return insert(waypoint, null);
    }

    /**
     * Inserts a new waypoint with an optional region. Its database identifier is generated automatically.
     *
     * @param waypoint GPX waypoint to store
     * @param region optional region name assigned to the waypoint
     * @return the inserted record and its generated identifier
     * @throws NullPointerException if {@code waypoint} is null
     * @throws RepositoryException if a database operation fails
     */
    public static Entry insert(WayPoint waypoint, String region) {
        validateWaypoint(waypoint);
        Entry entry = executeTransaction("insert POI waypoint", connection -> {
            long id = insertWaypoint(connection, waypoint, region);
            return find(connection, id);
        });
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
                statement.setLong(9, id);
                if (statement.executeUpdate() == 0) return null;
            }
            return find(connection, id);
        });
        if (entry == null) return Optional.empty();
        notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry));
        return Optional.of(entry);
    }

    /**
     * Replaces a waypoint, its region, and its complete tag and collection assignments atomically.
     * Duplicate names are ignored, unused tags and categories are retained, and missing categories
     * are created without descriptions in the same transaction.
     * A successful update emits one event after commit.
     *
     * @param id positive database record identifier
     * @param waypoint replacement waypoint
     * @param region replacement region, or null to clear it
     * @param tags desired exact tag names; empty clears assignments
     * @param collections desired category names, matched without regard to case; empty clears assignments
     * @throws IllegalArgumentException if the ID or a name is invalid, or a name contains a wildcard character
     * @throws NullPointerException if the waypoint, a collection of names, or a name is null
     * @throws RepositoryException if a database operation fails
     */
    public static Optional<Entry> update(long id, WayPoint waypoint, String region, Collection<String> tags,
                                         Collection<String> collections) {
        validateId(id);
        validateWaypoint(waypoint);
        List<String> tagNames = validatedNames(tags, "tag");
        List<String> collectionNames = validatedCategoryNames(collections);
        Entry entry = executeTagTransaction("update POI waypoint and assignments " + id, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(UPDATE_WAYPOINT)) {
                bindWaypoint(statement, waypoint, 1);
                statement.setLong(9, id);
                if (statement.executeUpdate() == 0) return null;
            }
            try (PreparedStatement statement = connection.prepareStatement("UPDATE " + POI_TABLE
                    + " SET \"region\" = ? WHERE \"id\" = ?")) {
                bindNullableString(statement, 1, region);
                statement.setLong(2, id);
                statement.executeUpdate();
            }
            List<Long> collectionIds = new ArrayList<>();
            for (String name : collectionNames) {
                long collectionId = ensureCategory(connection, name);
                if (!collectionIds.contains(collectionId)) collectionIds.add(collectionId);
            }
            for (String table : List.of(TAG_MEMBERSHIP_TABLE, COLLECTION_MEMBERSHIP_TABLE)) {
                try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + table + " WHERE poi_id = ?")) {
                    statement.setLong(1, id);
                    statement.executeUpdate();
                }
            }
            for (String name : tagNames) {
                long tagId = ensureTag(connection, name);
                if (!relationExists(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, id)) {
                    insertRelation(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, id);
                }
            }
            for (long collectionId : collectionIds) {
                insertRelation(connection, COLLECTION_MEMBERSHIP_TABLE, "collection_id", collectionId, id);
            }
            return find(connection, id);
        });
        if (entry == null) return Optional.empty();
        notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry));
        return Optional.of(entry);
    }

    /**
     * Assigns or clears the Garmin symbol name for a stored waypoint.
     *
     * @param id positive POI identifier
     * @param symbol Garmin symbol name, or {@code null} to clear it
     * @return the updated record, or empty when no record has that identifier
     * @throws IllegalArgumentException if {@code id} is not positive
     * @throws RepositoryException if a database operation fails
     */
    public static Optional<Entry> updateSymbol(long id, String symbol) {
        validateId(id);
        Entry entry = executeTransaction("update POI symbol " + id, connection -> {
            try (PreparedStatement statement = connection.prepareStatement("UPDATE " + POI_TABLE
                    + " SET \"symbol\" = ?, \"modified_at\" = CURRENT_TIMESTAMP WHERE \"id\" = ?")) {
                bindNullableString(statement, 1, symbol);
                statement.setLong(2, id);
                if (statement.executeUpdate() == 0) return null;
            }
            return find(connection, id);
        });
        if (entry == null) return Optional.empty();
        notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry));
        return Optional.of(entry);
    }

    /**
     * Moves every POI with the exact source symbol to an existing destination symbol in one transaction.
     * Matching is case-sensitive and preserves whitespace and wildcard characters. Each changed POI
     * receives a new modification timestamp and one update event after commit; a same-symbol move is a no-op.
     *
     * @param currentSymbol exact symbol value to move
     * @param destinationSymbol exact existing symbol value to assign
     * @return the number of POIs whose symbols changed
     * @throws NullPointerException if either symbol is null
     * @throws IllegalArgumentException if the destination symbol does not currently exist
     * @throws RepositoryException if a database operation fails
     */
    public static int moveSymbol(String currentSymbol, String destinationSymbol) {
        Objects.requireNonNull(currentSymbol, "currentSymbol");
        Objects.requireNonNull(destinationSymbol, "destinationSymbol");
        List<Entry> changed = executeTransaction("move POI symbol", connection -> {
            try (PreparedStatement destination = connection.prepareStatement(
                    "SELECT 1 FROM " + POI_TABLE + " WHERE \"symbol\" = ?")) {
                destination.setString(1, destinationSymbol);
                try (ResultSet result = destination.executeQuery()) {
                    if (!result.next()) {
                        throw new IllegalArgumentException("Unknown POI destination symbol: " + destinationSymbol);
                    }
                }
            }
            if (currentSymbol.equals(destinationSymbol)) return List.of();

            List<Entry> sources = selectEntries(connection, "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE
                    + " WHERE \"symbol\" = ? ORDER BY \"id\" FOR UPDATE",
                    statement -> statement.setString(1, currentSymbol));
            List<Entry> updated = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement("UPDATE " + POI_TABLE
                    + " SET \"symbol\" = ?, \"modified_at\" = CURRENT_TIMESTAMP "
                    + "WHERE \"id\" = ? AND \"symbol\" = ?")) {
                for (Entry source : sources) {
                    statement.setString(1, destinationSymbol);
                    statement.setLong(2, source.id());
                    statement.setString(3, currentSymbol);
                    if (statement.executeUpdate() != 1) {
                        throw new SQLException("POI symbol changed during move: " + source.id());
                    }
                    Entry entry = find(connection, source.id());
                    if (entry == null) throw new SQLException("POI disappeared during symbol move: " + source.id());
                    updated.add(entry);
                }
            }
            return List.copyOf(updated);
        });
        changed.forEach(entry -> notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry)));
        return changed.size();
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
                    "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE + " WHERE \"id\" = ?")) {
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
                "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE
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
                "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE + " ORDER BY \"id\"", statement -> { }));
    }

    /**
     * Returns all non-null waypoint symbols as an immutable, distinct list in natural order.
     *
     * @return the exact symbol values used by stored POIs, without duplicates
     * @throws RepositoryException if the POI records cannot be read
     */
    public static List<String> findSymbols() {
        return findAll().stream()
                .flatMap(entry -> entry.waypoint().getSymbol().stream())
                .distinct()
                .sorted()
                .toList();
    }

    public static List<Entry> findAll(Runnable rowRead) {
        return executeRead("list POIs", connection -> {
            List<Entry> entries = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE + " ORDER BY \"id\"");
                 ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    rowRead.run();
                    entries.add(entryFrom(result));
                }
            }
            return entries;
        });
    }

    /**
     * Creates a named category/collection for curated waypoints. Catalog names are unique without regard to case.
     *
     * @param name unique collection name
     * @param description optional description of the collection
     * @return the persisted collection
     * @throws IllegalArgumentException if the name is blank, exceeds the supported length, or contains a wildcard
     * @throws NullPointerException if {@code name} is null
     * @throws RepositoryException if a case-insensitive duplicate exists or storage fails
     */
    public static CollectionInfo createCollection(String name, String description) {
        validateCategoryName(name);
        return executeTagTransaction("create POI collection", connection -> {
            if (!findCollectionsIgnoreCase(connection, name).isEmpty()) {
                throw new SQLException("A POI category with that name already exists: " + name);
            }
            insertCollection(connection, name, description);
            return findCollection(connection, name);
        });
    }

    /**
     * Renames a collection and/or replaces its description. A replacement name cannot duplicate a catalog name
     * case-insensitively or contain category-search wildcard characters.
     *
     * @param currentName current exact collection name
     * @param name replacement collection name
     * @param description replacement description, or {@code null} to clear it
     * @return the updated collection, or empty when the current name does not exist
     * @throws IllegalArgumentException if either name is blank or the replacement name is invalid
     * @throws NullPointerException if either name is null
     * @throws RepositoryException if storage fails or a case-insensitive duplicate name exists
     */
    public static Optional<CollectionInfo> updateCollection(String currentName, String name, String description) {
        validateName(currentName, "collection");
        validateCategoryName(name);
        return executeTagTransaction("update POI collection", connection -> {
            CollectionRecord current = findCollectionRecord(connection, currentName);
            if (current == null) return Optional.empty();
            if (findCollectionsIgnoreCase(connection, name).stream()
                    .anyMatch(collection -> collection.collectionId() != current.collectionId())) {
                throw new SQLException("A POI category with that name already exists: " + name);
            }
            try (PreparedStatement statement = connection.prepareStatement("UPDATE " + COLLECTION_TABLE
                    + " SET name = ?, description = ? WHERE collection_id = ?")) {
                statement.setString(1, name);
                bindNullableString(statement, 2, description);
                statement.setLong(3, current.collectionId());
                if (statement.executeUpdate() == 0) return Optional.empty();
            }
            return Optional.of(findCollection(connection, name));
        });
    }

    /**
     * Lists all named collections in exact name order.
     *
     * @return immutable collection list
     * @throws RepositoryException if a database operation fails
     */
    public static List<CollectionInfo> findCollections() {
        return executeRead("list POI collections", PointOfInterest::selectCollections);
    }

    /**
     * Lists all named categories in the POI repository. Categories share the collection catalog and retain
     * collection descriptions for compatibility with existing repository clients.
     *
     * @return immutable category list ordered by name
     * @throws RepositoryException if a database operation fails
     */
    public static List<CollectionInfo> findCategories() {
        return findCollections();
    }

    /**
     * Creates a category if no case-insensitive match already exists.
     *
     * @param name category name
     * @return whether a new category was created
     * @throws IllegalArgumentException if the name is blank, too long, or contains a wildcard character
     * @throws NullPointerException if {@code name} is null
     * @throws RepositoryException if storage fails
     */
    public static boolean createCategory(String name) {
        validateCategoryName(name);
        return executeTagTransaction("create POI category", connection -> {
            if (!findCollectionsIgnoreCase(connection, name).isEmpty()) return false;
            insertCollection(connection, name, null);
            return true;
        });
    }

    /**
     * Renames an exact category, merging memberships into a case-insensitive match when one exists.
     * The destination description is retained during a merge; a simple rename retains the source description.
     * Affected POIs receive one timestamp update and one observer event after commit.
     *
     * @param currentName exact existing category name to rename
     * @param newName requested replacement name
     * @return whether the source category existed and the operation completed
     * @throws NullPointerException if either name is null
     * @throws IllegalArgumentException if the current name is blank or the replacement name is invalid
     * @throws RepositoryException if a database operation fails
     */
    public static boolean renameCategory(String currentName, String newName) {
        validateName(currentName, "category");
        validateCategoryName(newName);
        CategoryRename rename = executeTagTransaction("rename POI category", connection -> {
            CollectionRecord source = findCollectionRecord(connection, currentName);
            if (source == null) return new CategoryRename(false, List.of());

            List<CollectionRecord> destinationMatches = findCollectionsIgnoreCase(connection, newName);
            List<CollectionRecord> otherMatches = destinationMatches.stream()
                    .filter(category -> category.collectionId() != source.collectionId()).toList();
            if (otherMatches.isEmpty()) {
                if (source.name().equals(newName)) return new CategoryRename(true, List.of());
                List<Long> poiIds = lockPois(connection,
                        selectPoiIdsForCollections(connection, List.of(source.collectionId())));
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE " + COLLECTION_TABLE + " SET name = ? WHERE collection_id = ?")) {
                    statement.setString(1, newName);
                    statement.setLong(2, source.collectionId());
                    if (statement.executeUpdate() != 1) {
                        throw new SQLException("POI category disappeared during rename");
                    }
                }
                return new CategoryRename(true, updateAffectedPois(connection, poiIds));
            }

            CollectionRecord canonical = destinationMatches.stream()
                    .filter(category -> category.name().equals(newName)).findFirst().orElse(otherMatches.getFirst());
            List<Long> categoryIdsToRemove = destinationMatches.stream()
                    .filter(category -> category.collectionId() != canonical.collectionId())
                    .map(CollectionRecord::collectionId).distinct().sorted().toList();
            if (canonical.collectionId() != source.collectionId()
                    && !categoryIdsToRemove.contains(source.collectionId())) {
                categoryIdsToRemove = new ArrayList<>(categoryIdsToRemove);
                categoryIdsToRemove.add(source.collectionId());
                categoryIdsToRemove = categoryIdsToRemove.stream().distinct().sorted().toList();
            }

            List<Long> poiIds = lockPois(connection,
                    selectPoiIdsForCollections(connection, categoryIdsToRemove));
            for (long poiId : poiIds) {
                for (long categoryId : categoryIdsToRemove) {
                    if (relationExists(connection, COLLECTION_MEMBERSHIP_TABLE, "collection_id", categoryId, poiId)
                            && !relationExists(connection, COLLECTION_MEMBERSHIP_TABLE, "collection_id",
                            canonical.collectionId(), poiId)) {
                        insertRelation(connection, COLLECTION_MEMBERSHIP_TABLE, "collection_id",
                                canonical.collectionId(), poiId);
                    }
                }
            }
            String placeholders = String.join(", ", java.util.Collections.nCopies(categoryIdsToRemove.size(), "?"));
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM "
                    + COLLECTION_MEMBERSHIP_TABLE + " WHERE collection_id IN (" + placeholders + ")")) {
                for (int index = 0; index < categoryIdsToRemove.size(); index++) {
                    statement.setLong(index + 1, categoryIdsToRemove.get(index));
                }
                statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM "
                    + COLLECTION_TABLE + " WHERE collection_id IN (" + placeholders + ")")) {
                for (int index = 0; index < categoryIdsToRemove.size(); index++) {
                    statement.setLong(index + 1, categoryIdsToRemove.get(index));
                }
                if (statement.executeUpdate() != categoryIdsToRemove.size()) {
                    throw new SQLException("A POI category disappeared during merge");
                }
            }
            return new CategoryRename(true, updateAffectedPois(connection, poiIds));
        });
        rename.updatedEntries().forEach(entry -> notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry)));
        return rename.renamed();
    }

    /**
     * Deletes exact category names, removing their POI memberships in the same transaction.
     * Affected POIs are timestamped once and notified only after commit.
     *
     * @param names exact category names to remove
     * @return number of category records deleted
     * @throws IllegalArgumentException if a name is blank or too long
     * @throws NullPointerException if the collection or one of its names is null
     * @throws RepositoryException if a database operation fails
     */
    public static int deleteCategories(Collection<String> names) {
        List<String> categoryNames = validatedNames(names, "category");
        if (categoryNames.isEmpty()) return 0;
        String placeholders = String.join(", ", java.util.Collections.nCopies(categoryNames.size(), "?"));
        CategoryDeletion deletion = executeTagTransaction("delete POI categories", connection -> {
            List<Long> categoryIds = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement("SELECT collection_id FROM "
                    + COLLECTION_TABLE + " WHERE name IN (" + placeholders + ") ORDER BY collection_id")) {
                for (int index = 0; index < categoryNames.size(); index++) {
                    statement.setString(index + 1, categoryNames.get(index));
                }
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) categoryIds.add(result.getLong(1));
                }
            }

            List<Long> poiIds = lockPois(connection, selectPoiIdsForCollections(connection, categoryIds));
            String categoryIdPlaceholders = String.join(", ", java.util.Collections.nCopies(categoryIds.size(), "?"));
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM "
                    + COLLECTION_MEMBERSHIP_TABLE + " WHERE collection_id IN (" + categoryIdPlaceholders + ")")) {
                for (int index = 0; index < categoryIds.size(); index++) {
                    statement.setLong(index + 1, categoryIds.get(index));
                }
                statement.executeUpdate();
            }
            List<Entry> changed = updateAffectedPois(connection, poiIds);
            int deleted;
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + COLLECTION_TABLE
                    + " WHERE name IN (" + placeholders + ")")) {
                for (int index = 0; index < categoryNames.size(); index++) {
                    statement.setString(index + 1, categoryNames.get(index));
                }
                deleted = statement.executeUpdate();
            }
            return new CategoryDeletion(deleted, changed);
        });
        deletion.updatedEntries().forEach(entry -> notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry)));
        return deletion.deletedCategoryCount();
    }

    /**
     * Deletes a collection and its memberships, updating and notifying all affected POIs.
     *
     * @param name exact collection name
     * @return whether the collection existed and was deleted
     * @throws IllegalArgumentException if the name is blank or exceeds the supported length
     * @throws NullPointerException if {@code name} is null
     * @throws RepositoryException if a database operation fails
     */
    public static boolean deleteCollection(String name) {
        validateName(name, "collection");
        List<Entry> changed = executeTagTransaction("delete POI collection", connection -> {
            try (PreparedStatement statement = connection.prepareStatement("UPDATE " + POI_TABLE
                    + " SET \"modified_at\" = CURRENT_TIMESTAMP WHERE \"id\" IN (SELECT poi_id FROM "
                    + COLLECTION_MEMBERSHIP_TABLE + " WHERE collection_id = (SELECT collection_id FROM "
                    + COLLECTION_TABLE + " WHERE name = ?))")) {
                statement.setString(1, name);
                statement.executeUpdate();
            }
            List<Entry> entries = selectEntries(connection, "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE
                    + " WHERE \"id\" IN (SELECT poi_id FROM " + COLLECTION_MEMBERSHIP_TABLE
                    + " WHERE collection_id = (SELECT collection_id FROM " + COLLECTION_TABLE
                    + " WHERE name = ?)) ORDER BY \"id\"", statement -> statement.setString(1, name));
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM " + COLLECTION_TABLE + " WHERE name = ?")) {
                statement.setString(1, name);
                if (statement.executeUpdate() == 0) return null;
            }
            return entries;
        });
        if (changed == null) return false;
        changed.forEach(entry -> notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry)));
        return true;
    }

    /**
     * Adds a POI to the named category/collection using a case-insensitive catalog match. Repeating an existing
     * assignment has no effect.
     *
     * @param id positive POI identifier
     * @param collectionName category name, matched without regard to case
     * @throws IllegalArgumentException if the ID is invalid, the POI or category is missing, or the name is invalid
     * @throws NullPointerException if {@code collectionName} is null
     * @throws RepositoryException if a database operation fails
     */
    public static void addToCollection(long id, String collectionName) {
        synchronized (TAG_CATALOG_LOCK) {
            notifyRelationshipChange(id, "add POI to collection", connection -> {
                validateCategoryName(collectionName);
                long collectionId = requireCategoryId(connection, collectionName);
                requirePoi(connection, id);
                if (relationExists(connection, COLLECTION_MEMBERSHIP_TABLE, "collection_id", collectionId, id)) {
                    return null;
                }
                insertRelation(connection, COLLECTION_MEMBERSHIP_TABLE, "collection_id", collectionId, id);
                updateModifiedAt(connection, id);
                return find(connection, id);
            });
        }
    }

    /**
     * Removes a POI from the named collection.
     *
     * @param id positive POI identifier
     * @param collectionName exact collection name
     * @return whether a membership was removed
     * @throws IllegalArgumentException if the ID is invalid or the collection name is invalid
     * @throws NullPointerException if {@code collectionName} is null
     * @throws RepositoryException if a database operation fails
     */
    public static boolean removeFromCollection(long id, String collectionName) {
        validateId(id);
        validateName(collectionName, "collection");
        Entry changed = executeTagTransaction("remove POI from collection", connection -> {
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM "
                    + COLLECTION_MEMBERSHIP_TABLE + " WHERE poi_id = ? AND collection_id = (SELECT collection_id FROM "
                    + COLLECTION_TABLE + " WHERE name = ?)")) {
                statement.setLong(1, id);
                statement.setString(2, collectionName);
                if (statement.executeUpdate() == 0) return null;
            }
            updateModifiedAt(connection, id);
            return find(connection, id);
        });
        if (changed == null) return false;
        notifyObservers(new ChangeEvent(ChangeType.UPDATE, changed));
        return true;
    }

    /**
     * Lists a POI's collection memberships in collection-name order.
     *
     * @param id positive POI identifier
     * @return immutable collection list
     * @throws IllegalArgumentException if the ID is invalid
     * @throws RepositoryException if a database operation fails
     */
    public static List<CollectionInfo> collectionsFor(long id) {
        validateId(id);
        return executeRead("list POI collections", connection -> selectCollections(connection,
                "SELECT c.name, c.description FROM " + COLLECTION_TABLE + " c JOIN "
                        + COLLECTION_MEMBERSHIP_TABLE + " m ON m.collection_id = c.collection_id "
                        + "WHERE m.poi_id = ? ORDER BY c.name", statement -> statement.setLong(1, id)));
    }

    /**
     * Adds a tag to a POI, creating the tag name when needed. Repeating an assignment has no effect.
     *
     * @param id positive POI identifier
     * @param tagName exact tag name
     * @throws IllegalArgumentException if the ID is invalid, the POI is missing, or the tag name is invalid
     * @throws NullPointerException if {@code tagName} is null
     * @throws RepositoryException if a database operation fails
     */
    public static void addTag(long id, String tagName) {
        synchronized (TAG_CATALOG_LOCK) {
            notifyRelationshipChange(id, "add POI tag", connection -> {
                validateTagName(tagName);
                requirePoi(connection, id);
                long tagId = ensureTag(connection, tagName);
                if (relationExists(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, id)) return null;
                insertRelation(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, id);
                updateModifiedAt(connection, id);
                return find(connection, id);
            });
        }
    }

    /**
     * Replaces a POI's complete set of exact tag names in one transaction. Duplicate names are ignored;
     * an empty collection removes all memberships. Unused tag records are retained. A changed set
     * updates the POI timestamp and emits one update event after commit; a no-op emits none.
     *
     * @param id positive POI identifier
     * @param tagNames desired exact tag names
     * @throws IllegalArgumentException if the ID or a name is invalid, the POI is missing, or a tag contains a wildcard
     * @throws NullPointerException if the collection or a name is null
     * @throws RepositoryException if a database operation fails
     */
    public static void replaceTags(long id, Collection<String> tagNames) {
        validateId(id);
        List<String> names = validatedNames(tagNames, "tag");
        synchronized (TAG_CATALOG_LOCK) {
            notifyRelationshipChange(id, "replace POI tags", connection -> {
                try (PreparedStatement lock = connection.prepareStatement(
                        "SELECT \"id\" FROM " + POI_TABLE + " WHERE \"id\" = ? FOR UPDATE")) {
                    lock.setLong(1, id);
                    try (ResultSet result = lock.executeQuery()) {
                        if (!result.next()) throw new IllegalArgumentException("Unknown POI ID: " + id);
                    }
                }
                Set<String> existing = new LinkedHashSet<>(selectNames(connection,
                        "SELECT t.name FROM " + TAG_TABLE + " t JOIN " + TAG_MEMBERSHIP_TABLE
                                + " m ON m.tag_id = t.tag_id WHERE m.poi_id = ?",
                        statement -> statement.setLong(1, id)));
                Set<String> desired = new LinkedHashSet<>(names);
                if (sameTagNames(existing, desired)) return null;
                try (PreparedStatement delete = connection.prepareStatement("DELETE FROM " + TAG_MEMBERSHIP_TABLE
                        + " WHERE poi_id = ? AND tag_id = (SELECT tag_id FROM " + TAG_TABLE + " WHERE name = ?)")) {
                    for (String name : existing) {
                        if (!desired.contains(name)) {
                            delete.setLong(1, id);
                            delete.setString(2, name);
                            delete.executeUpdate();
                        }
                    }
                }
                for (String name : desired) {
                    if (!existing.contains(name)) {
                        long tagId = ensureTag(connection, name);
                        if (!relationExists(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, id)) {
                            insertRelation(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, id);
                        }
                    }
                }
                updateModifiedAt(connection, id);
                return find(connection, id);
            });
        }
    }

    /**
     * Applies explicit tag assignments and removals to all selected POIs in one transaction.
     * Unspecified memberships and unused tag records are preserved. Duplicate IDs and names are
     * ignored; overlapping assignments and removals are rejected. Each changed POI receives one
     * update event after commit, and unchanged POIs receive none.
     *
     * @param ids positive identifiers of existing POIs
     * @param assignedTags exact tag names to add
     * @param unassignedTags exact tag names to remove
     * @throws NullPointerException if a collection or any element is null
     * @throws IllegalArgumentException if an ID or name is invalid, a tag contains a wildcard, a POI is missing,
     *         or names overlap
     * @throws RepositoryException if a database operation fails
     */
    public static void changeTags(Collection<Long> ids, Collection<String> assignedTags,
                                  Collection<String> unassignedTags) {
        Objects.requireNonNull(ids, "ids");
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (Long id : ids) {
            Objects.requireNonNull(id, "id");
            validateId(id);
            uniqueIds.add(id);
        }
        List<String> assigned = validatedNames(assignedTags, "tag");
        List<String> unassigned = validatedNames(unassignedTags, "tag");
        if (assigned.stream().anyMatch(unassigned::contains)) {
            throw new IllegalArgumentException("A tag cannot be both assigned and unassigned");
        }
        List<Long> orderedIds = uniqueIds.stream().sorted().toList();
        List<Entry> changed = executeTagTransaction("change POI tags", connection -> {
            try (PreparedStatement lock = connection.prepareStatement(
                    "SELECT \"id\" FROM " + POI_TABLE + " WHERE \"id\" = ? FOR UPDATE")) {
                for (long id : orderedIds) {
                    lock.setLong(1, id);
                    try (ResultSet result = lock.executeQuery()) {
                        if (!result.next()) throw new IllegalArgumentException("Unknown POI ID: " + id);
                    }
                }
            }
            List<Entry> updates = new ArrayList<>();
            try (PreparedStatement delete = connection.prepareStatement("DELETE FROM " + TAG_MEMBERSHIP_TABLE
                    + " WHERE poi_id = ? AND tag_id = (SELECT tag_id FROM " + TAG_TABLE + " WHERE name = ?)")) {
                for (long id : orderedIds) {
                    boolean modified = false;
                    for (String name : unassigned) {
                        delete.setLong(1, id);
                        delete.setString(2, name);
                        modified |= delete.executeUpdate() > 0;
                    }
                    for (String name : assigned) {
                        long tagId = ensureTag(connection, name);
                        if (!relationExists(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, id)) {
                            insertRelation(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, id);
                            modified = true;
                        }
                    }
                    if (modified) {
                        updateModifiedAt(connection, id);
                        updates.add(find(connection, id));
                    }
                }
            }
            return updates;
        });
        for (Entry entry : changed) notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry));
    }

    /**
     * Removes a tag from a POI.
     *
     * @param id positive POI identifier
     * @param tagName exact tag name
     * @return whether a membership was removed
     * @throws IllegalArgumentException if the ID is invalid or the tag name is invalid
     * @throws NullPointerException if {@code tagName} is null
     * @throws RepositoryException if a database operation fails
     */
    public static boolean removeTag(long id, String tagName) {
        validateId(id);
        validateName(tagName, "tag");
        Entry changed = executeTagTransaction("remove POI tag", connection -> {
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM "
                    + TAG_MEMBERSHIP_TABLE + " WHERE poi_id = ? AND tag_id = (SELECT tag_id FROM " + TAG_TABLE
                    + " WHERE name = ?)")) {
                statement.setLong(1, id);
                statement.setString(2, tagName);
                if (statement.executeUpdate() == 0) return null;
            }
            updateModifiedAt(connection, id);
            return find(connection, id);
        });
        if (changed == null) return false;
        notifyObservers(new ChangeEvent(ChangeType.UPDATE, changed));
        return true;
    }

    /**
     * Lists the tags assigned to a POI in exact name order.
     *
     * @param id positive POI identifier
     * @return immutable tag list
     * @throws IllegalArgumentException if the ID is invalid
     * @throws RepositoryException if a database operation fails
     */
    public static List<String> tagsFor(long id) {
        validateId(id);
        return executeRead("list POI tags", connection -> selectNames(connection,
                "SELECT t.name FROM " + TAG_TABLE + " t JOIN " + TAG_MEMBERSHIP_TABLE
                        + " m ON m.tag_id = t.tag_id WHERE m.poi_id = ? ORDER BY t.name",
                statement -> statement.setLong(1, id)));
    }

    /**
     * Lists all tag names, including names with no current POI memberships.
     *
     * @return immutable tag-name list
     * @throws RepositoryException if a database operation fails
     */
    public static List<String> findTags() {
        return executeRead("list POI tag names", connection -> selectNames(connection,
                "SELECT name FROM " + TAG_TABLE + " ORDER BY name", statement -> { }));
    }

    /**
     * Adds an unassigned tag to the system-wide catalog.
     * Catalog creation rejects names that already exist without regard to case.
     *
     * @param name tag name to add
     * @return whether a new tag record was created
     * @throws NullPointerException if {@code name} is null
     * @throws IllegalArgumentException if the name is blank, too long, or contains a wildcard character
     * @throws RepositoryException if a database operation fails
     */
    public static boolean createTag(String name) {
        validateTagName(name);
        return executeTagTransaction("create POI tag", connection -> {
            List<String> existing = selectNames(connection, "SELECT name FROM " + TAG_TABLE, statement -> { });
            if (existing.stream().anyMatch(tag -> tag.equalsIgnoreCase(name))) return false;
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO " + TAG_TABLE + " (name) VALUES (?)")) {
                statement.setString(1, name);
                if (statement.executeUpdate() != 1) throw new SQLException("POI tag insert did not create one row");
            }
            return true;
        });
    }

    /**
     * Renames an exact catalog tag, merging its assignments into an existing case-insensitive match when present.
     * Legacy case variants of the destination are consolidated into one catalog row as part of the merge.
     * Affected POIs receive one timestamp update and one observer event after the transaction commits.
     *
     * @param currentName exact existing tag name to rename
     * @param newName requested replacement name
     * @return whether the source tag existed and the operation completed
     * @throws NullPointerException if either name is null
     * @throws IllegalArgumentException if the current name is blank or the replacement name is invalid
     * @throws RepositoryException if a database operation fails
     */
    public static boolean renameTag(String currentName, String newName) {
        validateName(currentName, "tag");
        validateTagName(newName);
        TagRename rename = executeTagTransaction("rename POI tag", connection -> {
            TagRecord source = findTag(connection, currentName);
            if (source == null) return new TagRename(false, List.of());

            List<TagRecord> destinationMatches = findTagsIgnoreCase(connection, newName);
            List<TagRecord> otherMatches = destinationMatches.stream()
                    .filter(tag -> tag.tagId() != source.tagId()).toList();
            if (otherMatches.isEmpty()) {
                if (!source.name().equals(newName)) {
                    List<Long> poiIds = lockPois(connection, selectPoiIdsForTags(connection, List.of(source.tagId())));
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE " + TAG_TABLE + " SET name = ? WHERE tag_id = ?")) {
                        statement.setString(1, newName);
                        statement.setLong(2, source.tagId());
                        if (statement.executeUpdate() != 1) throw new SQLException("POI tag disappeared during rename");
                    }
                    List<Entry> entries = updateAffectedPois(connection, poiIds);
                    return new TagRename(true, entries);
                }
                return new TagRename(true, List.of());
            }

            TagRecord canonical = destinationMatches.stream().filter(tag -> tag.name().equals(newName))
                    .findFirst().orElse(otherMatches.getFirst());
            List<Long> tagIdsToRemove = destinationMatches.stream()
                    .filter(tag -> tag.tagId() != canonical.tagId())
                    .map(TagRecord::tagId).distinct().sorted().toList();
            if (canonical.tagId() != source.tagId() && !tagIdsToRemove.contains(source.tagId())) {
                tagIdsToRemove = new ArrayList<>(tagIdsToRemove);
                tagIdsToRemove.add(source.tagId());
                tagIdsToRemove = tagIdsToRemove.stream().distinct().sorted().toList();
            }

            List<Long> poiIds = lockPois(connection, selectPoiIdsForTags(connection, tagIdsToRemove));
            for (long poiId : poiIds) {
                for (long tagId : tagIdsToRemove) {
                    if (relationExists(connection, TAG_MEMBERSHIP_TABLE, "tag_id", tagId, poiId)
                            && !relationExists(connection, TAG_MEMBERSHIP_TABLE, "tag_id", canonical.tagId(), poiId)) {
                        insertRelation(connection, TAG_MEMBERSHIP_TABLE, "tag_id", canonical.tagId(), poiId);
                    }
                }
            }
            String placeholders = String.join(", ", java.util.Collections.nCopies(tagIdsToRemove.size(), "?"));
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM "
                    + TAG_MEMBERSHIP_TABLE + " WHERE tag_id IN (" + placeholders + ")")) {
                for (int index = 0; index < tagIdsToRemove.size(); index++) {
                    statement.setLong(index + 1, tagIdsToRemove.get(index));
                }
                statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM " + TAG_TABLE + " WHERE tag_id IN (" + placeholders + ")")) {
                for (int index = 0; index < tagIdsToRemove.size(); index++) {
                    statement.setLong(index + 1, tagIdsToRemove.get(index));
                }
                if (statement.executeUpdate() != tagIdsToRemove.size()) {
                    throw new SQLException("A POI tag disappeared during merge");
                }
            }
            return new TagRename(true, updateAffectedPois(connection, poiIds));
        });
        rename.updatedEntries().forEach(entry -> notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry)));
        return rename.renamed();
    }

    /**
     * Deletes exact tag names, removing their POI memberships and updating affected POI timestamps
     * in the same transaction. Observers are notified once for each affected POI after commit.
     *
     * @param names exact tag names to delete
     * @return number of tag records deleted
     * @throws NullPointerException if the collection or a name is null
     * @throws IllegalArgumentException if a name is blank or exceeds 512 characters
     * @throws RepositoryException if a database operation fails
     */
    public static int deleteTags(Collection<String> names) {
        List<String> tagNames = validatedNames(names, "tag");
        if (tagNames.isEmpty()) return 0;
        String placeholders = String.join(", ", java.util.Collections.nCopies(tagNames.size(), "?"));
        TagDeletion deletion = executeTagTransaction("delete POI tags", connection -> {
            List<Long> poiIds = new ArrayList<>();
            String affectedPoiSql = "SELECT DISTINCT m.poi_id FROM " + TAG_MEMBERSHIP_TABLE + " m JOIN "
                    + TAG_TABLE + " t ON t.tag_id = m.tag_id WHERE t.name IN (" + placeholders
                    + ") ORDER BY m.poi_id";
            try (PreparedStatement statement = connection.prepareStatement(affectedPoiSql)) {
                for (int index = 0; index < tagNames.size(); index++) statement.setString(index + 1, tagNames.get(index));
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) poiIds.add(result.getLong(1));
                }
            }

            List<Long> lockedPoiIds = new ArrayList<>();
            try (PreparedStatement lock = connection.prepareStatement(
                    "SELECT \"id\" FROM " + POI_TABLE + " WHERE \"id\" = ? FOR UPDATE")) {
                for (long id : poiIds) {
                    lock.setLong(1, id);
                    try (ResultSet result = lock.executeQuery()) {
                        if (result.next()) lockedPoiIds.add(id);
                    }
                }
            }

            int deletedMemberships;
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + TAG_MEMBERSHIP_TABLE
                    + " WHERE tag_id IN (SELECT tag_id FROM " + TAG_TABLE + " WHERE name IN ("
                    + placeholders + "))")) {
                for (int index = 0; index < tagNames.size(); index++) statement.setString(index + 1, tagNames.get(index));
                deletedMemberships = statement.executeUpdate();
            }

            List<Entry> updatedEntries = new ArrayList<>();
            if (deletedMemberships > 0) {
                for (long id : lockedPoiIds) updateModifiedAt(connection, id);
                for (long id : lockedPoiIds) {
                    Entry entry = find(connection, id);
                    if (entry != null) updatedEntries.add(entry);
                }
            }

            int deletedTagCount;
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM " + TAG_TABLE + " WHERE name IN (" + placeholders + ")")) {
                for (int index = 0; index < tagNames.size(); index++) statement.setString(index + 1, tagNames.get(index));
                deletedTagCount = statement.executeUpdate();
            }
            return new TagDeletion(deletedTagCount, List.copyOf(updatedEntries));
        });
        deletion.updatedEntries().forEach(entry -> notifyObservers(new ChangeEvent(ChangeType.UPDATE, entry)));
        return deletion.deletedTagCount();
    }

    /**
     * Finds POIs carrying every supplied tag. An empty tag list returns all POIs.
     *
     * @param tagNames required exact tag names
     * @return immutable matching entries sorted by ID
     * @throws IllegalArgumentException if a tag name is blank or too long
     * @throws NullPointerException if the collection or one of its names is null
     * @throws RepositoryException if a database operation fails
     */
    public static List<Entry> findByTags(Collection<String> tagNames) {
        return findByTagsAndCollections(tagNames, List.of());
    }

    /**
     * Finds POIs assigned to every supplied collection. An empty collection list returns all POIs.
     *
     * @param collectionNames required exact collection names
     * @return immutable matching entries sorted by ID
     * @throws IllegalArgumentException if a collection name is blank or too long
     * @throws NullPointerException if the collection or one of its names is null
     * @throws RepositoryException if a database operation fails
     */
    public static List<Entry> findByCollections(Collection<String> collectionNames) {
        return findByTagsAndCollections(List.of(), collectionNames);
    }

    /**
     * Finds POIs assigned to every supplied collection and carrying every supplied tag.
     * Both name sets are matched exactly and case-sensitively; an empty set imposes no restriction.
     *
     * @param tagNames required exact tag names
     * @param collectionNames required exact collection names
     * @return immutable matching entries sorted by ID
     * @throws IllegalArgumentException if any name is blank or too long
     * @throws NullPointerException if either collection or one of its names is null
     * @throws RepositoryException if a database operation fails
     */
    public static List<Entry> findByTagsAndCollections(Collection<String> tagNames,
                                                       Collection<String> collectionNames) {
        List<String> tags = validatedNames(tagNames, "tag");
        List<String> collections = validatedNames(collectionNames, "collection");
        StringBuilder sql = new StringBuilder("SELECT ").append(ENTRY_COLUMNS).append(" FROM ")
                .append(POI_TABLE).append(" WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>();
        appendAllOfFilter(sql, parameters, tags, TAG_MEMBERSHIP_TABLE, "tag_id", TAG_TABLE, "tag_id");
        appendAllOfFilter(sql, parameters, collections, COLLECTION_MEMBERSHIP_TABLE, "collection_id",
                COLLECTION_TABLE, "collection_id");
        sql.append(" ORDER BY \"id\"");
        return executeRead("search POIs by tags and collections", connection -> selectEntries(connection,
                sql.toString(), statement -> bindParameters(statement, parameters)));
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
                "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE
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
     * Deletes a POI only if every persisted field still matches the supplied scan snapshot.
     * The row is locked before comparison and deletion, preventing an edit between revalidation and removal.
     *
     * @param expected entry captured during the candidate scan
     * @return {@code true} when the unchanged entry was deleted; {@code false} when it was edited or removed
     * @throws NullPointerException if {@code expected} is null
     * @throws RepositoryException if a database operation fails
     */
    public static boolean deleteIfUnchanged(Entry expected) {
        Objects.requireNonNull(expected, "expected");
        Entry deleted = executeTransaction("delete unchanged POI " + expected.id(), connection -> {
            List<Entry> rows = selectEntries(connection, "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE
                    + " WHERE \"id\" = ? FOR UPDATE", statement -> statement.setLong(1, expected.id()));
            if (rows.isEmpty()) return null;
            Entry current = rows.getFirst();
            if (!sameEntrySnapshot(current, expected)) return null;
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM " + POI_TABLE + " WHERE \"id\" = ?")) {
                statement.setLong(1, expected.id());
                if (statement.executeUpdate() != 1) throw new SQLException("POI disappeared during conditional delete");
            }
            return current;
        });
        if (deleted == null) return false;
        notifyObservers(new ChangeEvent(ChangeType.DELETE, deleted));
        return true;
    }

    /**
     * Compares all repository-persisted values and timestamps of two materialized POI entries.
     *
     * @param first current entry
     * @param second scan snapshot
     * @return whether the entries represent the same persisted state
     */
    private static boolean sameEntrySnapshot(Entry first, Entry second) {
        WayPoint current = first.waypoint();
        WayPoint expected = second.waypoint();
        return first.id() == second.id()
                && Double.compare(current.getLatitude().doubleValue(), expected.getLatitude().doubleValue()) == 0
                && Double.compare(current.getLongitude().doubleValue(), expected.getLongitude().doubleValue()) == 0
                && sameOptionalElevation(current.getElevation(), expected.getElevation())
                && Objects.equals(current.getName().orElse(null), expected.getName().orElse(null))
                && Objects.equals(current.getComment().orElse(null), expected.getComment().orElse(null))
                && Objects.equals(current.getDescription().orElse(null), expected.getDescription().orElse(null))
                && Objects.equals(current.getSource().orElse(null), expected.getSource().orElse(null))
                && Objects.equals(current.getSymbol().orElse(null), expected.getSymbol().orElse(null))
                && Objects.equals(first.region(), second.region())
                && first.createdAt().equals(second.createdAt())
                && first.modifiedAt().equals(second.modifiedAt());
    }

    /**
     * Compares optional waypoint elevations by their stored numeric values.
     *
     * @param first current elevation
     * @param second scan-snapshot elevation
     * @return whether both elevations are absent or have equal numeric values
     */
    private static boolean sameOptionalElevation(Optional<Length> first, Optional<Length> second) {
        return first.isEmpty() ? second.isEmpty()
                : second.isPresent() && Double.compare(first.get().doubleValue(), second.get().doubleValue()) == 0;
    }

    /** Atomically combines selected duplicates, preserving the survivor's identity and creation time. */
    public static Entry mergeDuplicates(long survivorId, Collection<Long> duplicateIds) {
        validateId(survivorId);
        Objects.requireNonNull(duplicateIds, "duplicateIds");
        Set<Long> ids = new LinkedHashSet<>();
        for (Long id : duplicateIds) {
            Objects.requireNonNull(id, "duplicate ID");
            validateId(id);
            if (id == survivorId || !ids.add(id)) throw new IllegalArgumentException("Repeated POI ID");
        }
        if (ids.isEmpty()) throw new IllegalArgumentException("At least one duplicate is required");
        List<Long> lockIds = new ArrayList<>(ids);
        lockIds.add(survivorId);
        lockIds.sort(Long::compareTo);
        List<Entry> deleted = new ArrayList<>();
        Entry updated = executeTransaction("merge duplicate POIs", connection -> {
            List<Entry> locked = new ArrayList<>();
            for (long id : lockIds) {
                List<Entry> rows = selectEntries(connection, "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE
                        + " WHERE \"id\" = ? FOR UPDATE", statement -> statement.setLong(1, id));
                if (rows.isEmpty()) throw new IllegalArgumentException("POI not found: " + id);
                locked.add(rows.getFirst());
            }
            Entry original = locked.stream().filter(entry -> entry.id() == survivorId).findFirst().orElseThrow();
            for (Entry entry : locked) {
                if (entry.id() != survivorId) {
                    if (!DedupPointsService.samePoint(original, entry)) {
                        throw new IllegalArgumentException("POIs are not duplicates: " + entry.id());
                    }
                    deleted.add(entry);
                }
            }
            deleted.sort(java.util.Comparator.comparing(Entry::createdAt).thenComparingLong(Entry::id));
            WayPoint waypoint = original.waypoint();
            String region = original.region();
            for (Entry donor : deleted) {
                WayPoint source = donor.waypoint();
                WayPoint.Builder builder = waypoint.toBuilder();
                if (waypoint.getElevation().isEmpty()) source.getElevation().ifPresent(builder::ele);
                if (missing(waypoint.getName().orElse(null))) source.getName().filter(value -> !missing(value)).ifPresent(builder::name);
                if (missing(waypoint.getComment().orElse(null))) source.getComment().filter(value -> !missing(value)).ifPresent(builder::cmt);
                if (missing(waypoint.getDescription().orElse(null))) source.getDescription().filter(value -> !missing(value)).ifPresent(builder::desc);
                if (missing(waypoint.getSource().orElse(null))) source.getSource().filter(value -> !missing(value)).ifPresent(builder::src);
                if (missing(waypoint.getSymbol().orElse(null))) source.getSymbol().filter(value -> !missing(value)).ifPresent(builder::sym);
                if (missing(region) && !missing(donor.region())) region = donor.region();
                waypoint = builder.build();
                transferMemberships(connection, COLLECTION_MEMBERSHIP_TABLE, "collection_id", survivorId, donor.id());
                transferMemberships(connection, TAG_MEMBERSHIP_TABLE, "tag_id", survivorId, donor.id());
            }
            try (PreparedStatement statement = connection.prepareStatement(UPDATE_WAYPOINT)) {
                bindWaypoint(statement, waypoint, 1);
                statement.setLong(9, survivorId);
                statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement("UPDATE " + POI_TABLE
                    + " SET \"region\" = ? WHERE \"id\" = ?")) {
                statement.setString(1, region);
                statement.setLong(2, survivorId);
                statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + POI_TABLE + " WHERE \"id\" = ?")) {
                for (Entry entry : deleted) {
                    statement.setLong(1, entry.id());
                    statement.executeUpdate();
                }
            }
            return find(connection, survivorId);
        });
        notifyObservers(new ChangeEvent(ChangeType.UPDATE, updated));
        for (Entry entry : deleted) notifyObservers(new ChangeEvent(ChangeType.DELETE, entry));
        return updated;
    }

    private static boolean missing(String value) {
        return value == null || value.isBlank();
    }

    private static void transferMemberships(Connection connection, String table, String column, long survivorId,
                                            long donorId) throws SQLException {
        String sql = "INSERT INTO " + table + " (poi_id, " + column + ") SELECT ?, d." + column
                + " FROM " + table + " d WHERE d.poi_id = ? AND NOT EXISTS (SELECT 1 FROM " + table
                + " s WHERE s.poi_id = ? AND s." + column + " = d." + column + ")";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, survivorId);
            statement.setLong(2, donorId);
            statement.setLong(3, survivorId);
            statement.executeUpdate();
        }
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
                config.setJdbcUrl(JDBC_URL_PREFIX + absolutePath
                        + (autoServerEnabled ? JDBC_URL_OPTIONS : ""));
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
     * Creates or upgrades the POI schema without removing unrelated or legacy tables. Migration staging
     * survives H2's implicit DDL commits, while importing rows and marking each staged record complete
     * share one transaction so a retry cannot duplicate migrated waypoints.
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
            migratePoiWaypointColumns(connection, statement);
            ensurePoiMetadataColumns(connection, statement);
            if (!hasExpectedPoiColumns(connection)) {
                throw new SQLException("The POI table does not match the POI repository schema");
            }
            if (tableExists(connection, "PUBLIC", "POI_LEGACY")
                    || tableExists(connection, "PUBLIC", "POI_MIGRATION_STAGE")) {
                statement.execute(CREATE_MIGRATION_TABLE);
                stageLegacyWaypoints(connection);
                migrateStagedWaypoints(connection);
            }
            statement.execute(CREATE_COLLECTION_TABLE);
            statement.execute(CREATE_TAG_TABLE);
            statement.execute(CREATE_COLLECTION_MEMBERSHIP_TABLE);
            statement.execute(CREATE_TAG_MEMBERSHIP_TABLE);
            statement.execute(CREATE_COORDINATE_INDEX);
            if (tableExists(connection, "PUBLIC", "POI_LEGACY")
                    && tableExists(connection, "PUBLIC", "POI_MIGRATION_STAGE")) {
                statement.execute("DROP TABLE IF EXISTS poi_legacy");
                statement.execute("DROP TABLE IF EXISTS poi_migration_stage");
            } else if (tableExists(connection, "PUBLIC", "POI_MIGRATION_STAGE")) {
                statement.execute("DROP TABLE IF EXISTS poi_migration_stage");
            }
        }
    }

    /**
     * Renames retained waypoint fields and removes obsolete fields from recognized POI schemas. Each DDL
     * operation is checked against current metadata so initialization can safely resume after H2 commits it.
     *
     * @param connection active database connection
     * @param statement active schema statement
     * @throws SQLException if the schema is unrecognized or an operation cannot be completed
     */
    private static void migratePoiWaypointColumns(Connection connection, Statement statement) throws SQLException {
        List<String> columns = columnNames(connection, "PUBLIC", "POI");
        if (!RECOGNIZED_POI_COLUMNS.containsAll(columns)
                || !columns.containsAll(List.of("ID", "LATITUDE", "LONGITUDE"))) {
            throw new SQLException("The POI table contains an unrecognized schema; no columns were changed");
        }
        for (Map.Entry<String, String> rename : LEGACY_COLUMN_RENAMES.entrySet()) {
            if (columns.contains(rename.getKey()) && columns.contains(rename.getValue())) {
                throw new SQLException("Both legacy and replacement POI columns are present: "
                        + rename.getKey() + " and " + rename.getValue());
            }
        }
        for (Map.Entry<String, String> rename : LEGACY_COLUMN_RENAMES.entrySet()) {
            if (columns.contains(rename.getKey())) {
                statement.execute("ALTER TABLE \"POI\" RENAME COLUMN \""
                        + rename.getKey().toLowerCase(java.util.Locale.ROOT) + "\" TO \""
                        + rename.getValue().toLowerCase(java.util.Locale.ROOT) + "\"");
            }
        }
        ensurePoiWaypointColumns(connection, statement);
        for (String removedColumn : REMOVED_WAYPOINT_COLUMNS) {
            if (columnNames(connection, "PUBLIC", "POI").contains(removedColumn)) {
                statement.execute("ALTER TABLE \"POI\" DROP COLUMN \""
                        + removedColumn.toLowerCase(java.util.Locale.ROOT) + "\"");
            }
        }
    }

    /**
     * Adds any absent retained waypoint fields using their current GPX storage types.
     *
     * @param connection active database connection
     * @param statement active schema statement
     * @throws SQLException if a field cannot be added
     */
    private static void ensurePoiWaypointColumns(Connection connection, Statement statement) throws SQLException {
        List<String> columns = columnNames(connection, "PUBLIC", "POI");
        addColumnIfMissing(statement, columns, "ELEVATION", "DOUBLE PRECISION");
        addColumnIfMissing(statement, columns, "NAME", "CLOB");
        addColumnIfMissing(statement, columns, "COMMENT", "CLOB");
        addColumnIfMissing(statement, columns, "DESCRIPTION", "CLOB");
        addColumnIfMissing(statement, columns, "SOURCE", "CLOB");
        addColumnIfMissing(statement, columns, "SYMBOL", "CLOB");
    }

    /**
     * Adds one optional column only when it is absent from the table metadata.
     *
     * @param statement active schema statement
     * @param columns existing normalized column names
     * @param column desired column name
     * @param type SQL type declaration
     * @throws SQLException if the column cannot be added
     */
    private static void addColumnIfMissing(Statement statement, List<String> columns, String column, String type)
            throws SQLException {
        if (!columns.contains(column)) {
            statement.execute("ALTER TABLE \"POI\" ADD COLUMN \""
                    + column.toLowerCase(java.util.Locale.ROOT) + "\" " + type);
        }
    }

    /**
     * Adds region, creation and modification columns to an existing GPX waypoint table, initializing legacy
     * rows with the database migration time rather than their waypoint timestamps.
     *
     * @param connection active database connection
     * @param statement active schema statement
     * @throws SQLException if a metadata column cannot be added
     */
    private static void ensurePoiMetadataColumns(Connection connection, Statement statement) throws SQLException {
        List<String> columns = columnNames(connection, "PUBLIC", "POI");
        if (!columns.contains("CREATED_AT")) {
            statement.execute("ALTER TABLE poi ADD COLUMN \"created_at\" TIMESTAMP WITH TIME ZONE "
                    + "NOT NULL DEFAULT CURRENT_TIMESTAMP");
        }
        if (!columns.contains("MODIFIED_AT")) {
            statement.execute("ALTER TABLE poi ADD COLUMN \"modified_at\" TIMESTAMP WITH TIME ZONE "
                    + "NOT NULL DEFAULT CURRENT_TIMESTAMP");
        }
        if (!columns.contains("REGION")) {
            statement.execute("ALTER TABLE poi ADD COLUMN \"region\" CLOB");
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
     * Confirms that the repository table contains exactly the supported waypoint, region, and timestamp columns.
     *
     * @param connection active database connection
     * @return true when the column names exactly match the schema
     * @throws SQLException if table metadata cannot be read
     */
    private static boolean hasExpectedPoiColumns(Connection connection) throws SQLException {
        if (!tableExists(connection, "PUBLIC", "POI")) return false;
        List<String> actual = columnNames(connection, "PUBLIC", "POI");
        List<String> expected = List.of("ID", "LATITUDE", "LONGITUDE", "ELEVATION", "NAME", "COMMENT",
                "DESCRIPTION", "SOURCE", "SYMBOL", "REGION", "CREATED_AT", "MODIFIED_AT");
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
                    + "FROM poi_legacy old WHERE NOT EXISTS (SELECT 1 FROM poi_migration_stage staged "
                    + "WHERE staged.element_type = old.element_type AND staged.osm_id = old.osm_id)");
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
     * Executes a tag, category, or assignment transaction while serializing catalog writers in this process.
     *
     * @param operation human-readable operation description
     * @param task transactional JDBC work
     * @param <T> result type
     * @return result from the committed operation
     * @throws RepositoryException if the operation or transaction fails
     */
    private static <T> T executeTagTransaction(String operation, SqlTask<T> task) {
        synchronized (TAG_CATALOG_LOCK) {
            return executeTransaction(operation, task);
        }
    }

    /**
     * Finds a collection by its exact name using the supplied connection.
     *
     * @param connection active database connection
     * @param name exact collection name
     * @return the stored collection, or {@code null} if absent
     * @throws SQLException if the query fails
     */
    private static CollectionInfo findCollection(Connection connection, String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT name, description FROM "
                + COLLECTION_TABLE + " WHERE name = ?")) {
            statement.setString(1, name);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new CollectionInfo(result.getString("name"),
                        result.getString("description")) : null;
            }
        }
    }

    /**
     * Finds an exact collection catalog row with its database identifier and description.
     *
     * @param connection active database connection
     * @param name exact collection name
     * @return matching record, or {@code null} if absent
     * @throws SQLException if the query fails
     */
    private static CollectionRecord findCollectionRecord(Connection connection, String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT collection_id, name, description FROM "
                + COLLECTION_TABLE + " WHERE name = ?")) {
            statement.setString(1, name);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new CollectionRecord(result.getLong("collection_id"),
                        result.getString("name"), result.getString("description")) : null;
            }
        }
    }

    /**
     * Finds collection records matching a name without regard to case, ordered by stable database ID.
     *
     * @param connection active database connection
     * @param name category name to compare
     * @return immutable matching collection records
     * @throws SQLException if the query fails
     */
    private static List<CollectionRecord> findCollectionsIgnoreCase(Connection connection, String name)
            throws SQLException {
        List<CollectionRecord> matches = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT collection_id, name, description FROM "
                + COLLECTION_TABLE + " ORDER BY collection_id");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String storedName = result.getString("name");
                if (storedName.equalsIgnoreCase(name)) {
                    matches.add(new CollectionRecord(result.getLong("collection_id"), storedName,
                            result.getString("description")));
                }
            }
        }
        return List.copyOf(matches);
    }

    /**
     * Inserts a category row and returns its generated collection identifier.
     *
     * @param connection active database connection
     * @param name validated category name
     * @param description optional description
     * @return generated category identifier
     * @throws SQLException if the category cannot be inserted or its ID cannot be read
     */
    private static long insertCollection(Connection connection, String name, String description) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO " + COLLECTION_TABLE
                + " (name, description) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, name);
            bindNullableString(statement, 2, description);
            if (statement.executeUpdate() != 1) throw new SQLException("POI category insert did not create one row");
            try (ResultSet result = statement.getGeneratedKeys()) {
                if (!result.next()) throw new SQLException("POI category insert returned no generated ID");
                return result.getLong(1);
            }
        }
    }

    /**
     * Finds or creates a category using case-insensitive catalog matching.
     *
     * @param connection active database connection
     * @param name validated category name
     * @return canonical collection identifier
     * @throws SQLException if the catalog cannot be queried or written
     */
    private static long ensureCategory(Connection connection, String name) throws SQLException {
        validateCategoryName(name);
        List<CollectionRecord> matches = findCollectionsIgnoreCase(connection, name);
        if (!matches.isEmpty()) return matches.getFirst().collectionId();
        return insertCollection(connection, name, null);
    }

    /**
     * Finds a category identifier by case-insensitive name or rejects an unknown name.
     *
     * @param connection active database connection
     * @param name validated category name
     * @return canonical collection identifier
     * @throws SQLException if the query fails
     * @throws IllegalArgumentException if the category does not exist
     */
    private static long requireCategoryId(Connection connection, String name) throws SQLException {
        validateCategoryName(name);
        List<CollectionRecord> matches = findCollectionsIgnoreCase(connection, name);
        if (matches.isEmpty()) throw new IllegalArgumentException("Unknown POI category: " + name);
        return matches.getFirst().collectionId();
    }

    /**
     * Reads collection records using the default ordered list query.
     *
     * @param connection active database connection
     * @return immutable collection list
     * @throws SQLException if the query fails
     */
    private static List<CollectionInfo> selectCollections(Connection connection) throws SQLException {
        return selectCollections(connection, "SELECT name, description FROM " + COLLECTION_TABLE
                + " ORDER BY name", statement -> { });
    }

    /**
     * Materializes collection rows returned by a prepared query.
     *
     * @param connection active database connection
     * @param sql SQL query selecting collection names and descriptions
     * @param binder prepared-statement parameter binder
     * @return immutable collection list
     * @throws SQLException if the query or binding fails
     */
    private static List<CollectionInfo> selectCollections(Connection connection, String sql, StatementBinder binder)
            throws SQLException {
        List<CollectionInfo> collections = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) collections.add(new CollectionInfo(result.getString("name"),
                        result.getString("description")));
            }
        }
        return List.copyOf(collections);
    }

    /**
     * Reads ordered string values from a prepared query.
     *
     * @param connection active database connection
     * @param sql SQL query selecting one {@code name} column
     * @param binder prepared-statement parameter binder
     * @return immutable list of names
     * @throws SQLException if the query or binding fails
     */
    private static List<String> selectNames(Connection connection, String sql, StatementBinder binder)
            throws SQLException {
        List<String> names = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) names.add(result.getString(1));
            }
        }
        return List.copyOf(names);
    }

    /**
     * Appends an all-of relationship condition and its bound names to a POI query.
     *
     * @param sql query being constructed
     * @param parameters bound parameter values in SQL order
     * @param names required exact names
     * @param membershipTable POI-to-name relation table
     * @param relationIdColumn relation table's name identifier column
     * @param nameTable table containing the names
     * @param nameIdColumn name table's identifier column
     */
    private static void appendAllOfFilter(StringBuilder sql, List<Object> parameters, List<String> names,
                                          String membershipTable, String relationIdColumn,
                                          String nameTable, String nameIdColumn) {
        if (names.isEmpty()) return;
        sql.append(" AND \"id\" IN (SELECT m.poi_id FROM ").append(membershipTable).append(" m JOIN ")
                .append(nameTable).append(" n ON n.").append(nameIdColumn).append(" = m.")
                .append(relationIdColumn).append(" WHERE n.name IN (");
        sql.append("?, ".repeat(names.size() - 1)).append("?) GROUP BY m.poi_id HAVING COUNT(DISTINCT n.name) = ?)");
        parameters.addAll(names);
        parameters.add(names.size());
    }

    /**
     * Binds string and integer search parameters in their prepared-statement order.
     *
     * @param statement prepared statement
     * @param parameters ordered parameter values
     * @throws SQLException if a parameter cannot be bound
     */
    private static void bindParameters(PreparedStatement statement, List<Object> parameters) throws SQLException {
        for (int index = 0; index < parameters.size(); index++) statement.setObject(index + 1, parameters.get(index));
    }

    /**
     * Validates and de-duplicates a collection of exact names without changing their text.
     *
     * @param names input names
     * @param kind description used in validation errors
     * @return immutable distinct names in encounter order
     * @throws NullPointerException if the collection or a name is null
     * @throws IllegalArgumentException if a name is blank or too long
     */
    private static List<String> validatedNames(Collection<String> names, String kind) {
        Objects.requireNonNull(names, "names");
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String name : names) unique.add(validateName(name, kind));
        return List.copyOf(unique);
    }

    /**
     * Validates and de-duplicates category names while rejecting search wildcard characters.
     *
     * @param names requested categories
     * @return immutable distinct names in encounter order
     * @throws NullPointerException if the collection or a name is null
     * @throws IllegalArgumentException if a name is blank, too long, or contains a wildcard character
     */
    private static List<String> validatedCategoryNames(Collection<String> names) {
        Objects.requireNonNull(names, "names");
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String name : names) unique.add(validateCategoryName(name));
        return List.copyOf(unique);
    }

    /**
     * Validates a collection or tag name against repository storage constraints.
     *
     * @param name exact name
     * @param kind description used in validation errors
     * @return the unchanged validated name
     * @throws NullPointerException if the name is null
     * @throws IllegalArgumentException if the name is blank or exceeds 512 characters
     */
    private static String validateName(String name, String kind) {
        Objects.requireNonNull(name, kind + " name");
        if (name.isBlank() || name.length() > 512) {
            throw new IllegalArgumentException("Invalid " + kind + " name");
        }
        return name;
    }

    /**
     * Validates a tag name and rejects wildcard characters reserved for tag searches.
     *
     * @param name exact tag name
     * @return the unchanged validated name
     * @throws NullPointerException if {@code name} is null
     * @throws IllegalArgumentException if the name is blank, too long, or contains a wildcard character
     */
    private static String validateTagName(String name) {
        validateName(name, "tag");
        for (int index = 0; index < name.length(); index++) {
            if (TAG_WILDCARD_CHARACTERS.indexOf(name.charAt(index)) >= 0) {
                throw new IllegalArgumentException("POI tag names cannot contain '*' or '?' wildcard characters");
            }
        }
        return name;
    }

    /**
     * Validates a category name and rejects wildcard characters reserved for category searches.
     *
     * @param name exact category name
     * @return the unchanged validated name
     * @throws NullPointerException if {@code name} is null
     * @throws IllegalArgumentException if the name is blank, too long, or contains a wildcard character
     */
    private static String validateCategoryName(String name) {
        validateName(name, "category");
        for (int index = 0; index < name.length(); index++) {
            if (TAG_WILDCARD_CHARACTERS.indexOf(name.charAt(index)) >= 0) {
                throw new IllegalArgumentException("POI category names cannot contain '*' or '?' wildcard characters");
            }
        }
        return name;
    }

    /**
     * Executes a relationship change and notifies POI observers after a successful commit.
     *
     * @param id positive POI identifier
     * @param operation operation description for repository errors
     * @param task transactional relationship operation
     * @throws IllegalArgumentException if the identifier is not positive
     * @throws RepositoryException if the operation fails
     */
    private static void notifyRelationshipChange(long id, String operation, SqlTask<Entry> task) {
        validateId(id);
        Entry changed = executeTransaction(operation, task);
        if (changed != null) notifyObservers(new ChangeEvent(ChangeType.UPDATE, changed));
    }


    /**
     * Ensures a tag record exists and returns its database identifier.
     *
     * @param connection active database connection
     * @param name exact tag name
     * @return tag identifier
     * @throws SQLException if the tag cannot be queried or created
     * @throws IllegalArgumentException if the name is invalid or contains a wildcard character
     */
    private static long ensureTag(Connection connection, String name) throws SQLException {
        validateTagName(name);
        List<TagRecord> matches = findTagsIgnoreCase(connection, name);
        if (!matches.isEmpty()) return matches.getFirst().tagId();
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO " + TAG_TABLE
                + " (name) VALUES (?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, name);
            if (statement.executeUpdate() != 1) throw new SQLException("POI tag insert did not create one row");
            try (ResultSet result = statement.getGeneratedKeys()) {
                if (!result.next()) throw new SQLException("POI tag insert returned no generated ID");
                return result.getLong(1);
            }
        }
    }

    /**
     * Finds an exact catalog row by its stored name.
     *
     * @param connection active database connection
     * @param name exact tag name
     * @return matching tag or {@code null} if absent
     * @throws SQLException if the query fails
     */
    private static TagRecord findTag(Connection connection, String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT tag_id, name FROM " + TAG_TABLE + " WHERE name = ?")) {
            statement.setString(1, name);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new TagRecord(result.getLong("tag_id"), result.getString("name")) : null;
            }
        }
    }

    /**
     * Finds catalog rows matching a name without regard to case, ordered by stable database ID.
     *
     * @param connection active database connection
     * @param name name to compare
     * @return immutable matching tag rows
     * @throws SQLException if the query fails
     */
    private static List<TagRecord> findTagsIgnoreCase(Connection connection, String name) throws SQLException {
        List<TagRecord> tags = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT tag_id, name FROM " + TAG_TABLE + " ORDER BY tag_id")) {
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    String storedName = result.getString("name");
                    if (storedName.equalsIgnoreCase(name)) {
                        tags.add(new TagRecord(result.getLong("tag_id"), storedName));
                    }
                }
            }
        }
        return List.copyOf(tags);
    }

    /**
     * Finds the POI IDs related to any supplied tag IDs.
     *
     * @param connection active database connection
     * @param tagIds tag record identifiers
     * @return affected POI identifiers in ascending order
     * @throws SQLException if the query fails
     */
    private static List<Long> selectPoiIdsForTags(Connection connection, List<Long> tagIds) throws SQLException {
        if (tagIds.isEmpty()) return List.of();
        String placeholders = String.join(", ", java.util.Collections.nCopies(tagIds.size(), "?"));
        List<Long> poiIds = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT DISTINCT poi_id FROM "
                + TAG_MEMBERSHIP_TABLE + " WHERE tag_id IN (" + placeholders + ") ORDER BY poi_id")) {
            for (int index = 0; index < tagIds.size(); index++) statement.setLong(index + 1, tagIds.get(index));
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) poiIds.add(result.getLong(1));
            }
        }
        return List.copyOf(poiIds);
    }

    /**
     * Finds the POI IDs related to any supplied category IDs.
     *
     * @param connection active database connection
     * @param categoryIds category record identifiers
     * @return affected POI identifiers in ascending order
     * @throws SQLException if the query fails
     */
    private static List<Long> selectPoiIdsForCollections(Connection connection, List<Long> categoryIds)
            throws SQLException {
        if (categoryIds.isEmpty()) return List.of();
        String placeholders = String.join(", ", java.util.Collections.nCopies(categoryIds.size(), "?"));
        List<Long> poiIds = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT DISTINCT poi_id FROM "
                + COLLECTION_MEMBERSHIP_TABLE + " WHERE collection_id IN (" + placeholders + ") ORDER BY poi_id")) {
            for (int index = 0; index < categoryIds.size(); index++) {
                statement.setLong(index + 1, categoryIds.get(index));
            }
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) poiIds.add(result.getLong(1));
            }
        }
        return List.copyOf(poiIds);
    }

    /**
     * Locks existing POI rows in ascending ID order to serialize updates with concurrent POI deletion.
     *
     * @param connection active database connection
     * @param poiIds candidate POI identifiers
     * @return identifiers that still exist and are now locked
     * @throws SQLException if locking fails
     */
    private static List<Long> lockPois(Connection connection, List<Long> poiIds) throws SQLException {
        List<Long> lockedIds = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT \"id\" FROM " + POI_TABLE + " WHERE \"id\" = ? FOR UPDATE")) {
            for (long id : poiIds) {
                statement.setLong(1, id);
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) lockedIds.add(id);
                }
            }
        }
        return List.copyOf(lockedIds);
    }

    /**
     * Updates and reads each affected POI once after category or tag assignments have been changed.
     *
     * @param connection active database connection
     * @param poiIds affected POI identifiers already locked in the transaction
     * @return immutable updated POI entries
     * @throws SQLException if the POIs cannot be updated or loaded
     */
    private static List<Entry> updateAffectedPois(Connection connection, List<Long> poiIds) throws SQLException {
        List<Entry> entries = new ArrayList<>();
        for (long poiId : poiIds) {
            updateModifiedAt(connection, poiId);
            Entry entry = find(connection, poiId);
            if (entry != null) entries.add(entry);
        }
        return List.copyOf(entries);
    }

    /**
     * Compares two sets of tag names without regard to case while preserving their exact stored spelling.
     *
     * @param first first set of names
     * @param second second set of names
     * @return whether the sets contain the same case-insensitive names
     */
    private static boolean sameTagNames(Set<String> first, Set<String> second) {
        return first.stream().allMatch(name -> second.stream().anyMatch(name::equalsIgnoreCase))
                && second.stream().allMatch(name -> first.stream().anyMatch(name::equalsIgnoreCase));
    }

    /**
     * Verifies that a POI exists before a relationship is created.
     *
     * @param connection active database connection
     * @param id POI identifier
     * @throws SQLException if the query fails
     * @throws IllegalArgumentException if no POI has the identifier
     */
    private static void requirePoi(Connection connection, long id) throws SQLException {
        if (find(connection, id) == null) throw new IllegalArgumentException("Unknown POI ID: " + id);
    }

    /**
     * Tests for an existing POI/name relationship.
     *
     * @param connection active database connection
     * @param table relation table
     * @param nameIdColumn relation name identifier column
     * @param nameId name identifier
     * @param poiId POI identifier
     * @return whether the relationship exists
     * @throws SQLException if the query fails
     */
    private static boolean relationExists(Connection connection, String table, String nameIdColumn,
                                          long nameId, long poiId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM " + table
                + " WHERE poi_id = ? AND " + nameIdColumn + " = ?")) {
            statement.setLong(1, poiId);
            statement.setLong(2, nameId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    /**
     * Inserts a POI/name relationship using the repository's fixed relationship table definitions.
     *
     * @param connection active database connection
     * @param table relation table
     * @param nameIdColumn relation name identifier column
     * @param nameId name identifier
     * @param poiId POI identifier
     * @throws SQLException if the relationship cannot be inserted
     */
    private static void insertRelation(Connection connection, String table, String nameIdColumn,
                                       long nameId, long poiId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO " + table
                + " (poi_id, " + nameIdColumn + ") VALUES (?, ?)")) {
            statement.setLong(1, poiId);
            statement.setLong(2, nameId);
            statement.executeUpdate();
        }
    }

    /**
     * Updates the repository modification time for a POI whose relationships changed.
     *
     * @param connection active database connection
     * @param id POI identifier
     * @throws SQLException if the update fails or the POI disappeared
     */
    private static void updateModifiedAt(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + POI_TABLE
                + " SET \"modified_at\" = CURRENT_TIMESTAMP WHERE \"id\" = ?")) {
            statement.setLong(1, id);
            if (statement.executeUpdate() != 1) throw new SQLException("POI disappeared during relationship update");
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
                    if (!result.next()) return find(connection, insertWaypoint(connection, waypoint));
                    id = result.getLong(1);
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(UPDATE_WAYPOINT)) {
                bindWaypoint(statement, waypoint, 1);
                statement.setLong(9, id);
                statement.executeUpdate();
            }
            return find(connection, id);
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
                "SELECT " + ENTRY_COLUMNS + " FROM " + POI_TABLE + " WHERE \"id\" = ?")) {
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
     * @return materialized waypoint entry with database metadata timestamps
     * @throws SQLException if a database value cannot be read
     */
    private static Entry entryFrom(ResultSet result) throws SQLException {
        WayPoint.Builder waypoint = WayPoint.builder()
                .lat(result.getDouble("latitude"))
                .lon(result.getDouble("longitude"));
        setIfPresent(result, "elevation", waypoint::ele);
        setIfPresent(result.getString("name"), waypoint::name);
        setIfPresent(result.getString("comment"), waypoint::cmt);
        setIfPresent(result.getString("description"), waypoint::desc);
        setIfPresent(result.getString("source"), waypoint::src);
        setIfPresent(result.getString("symbol"), waypoint::sym);
        OffsetDateTime createdAt = result.getObject("created_at", OffsetDateTime.class);
        OffsetDateTime modifiedAt = result.getObject("modified_at", OffsetDateTime.class);
        return new Entry(result.getLong("id"), waypoint.build(), createdAt.toInstant(), modifiedAt.toInstant(),
                result.getString("region"));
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
     * Inserts all standard GPX waypoint fields and obtains the database-generated ID.
     *
     * @param connection active database connection
     * @param waypoint waypoint to insert
     * @return generated identifier
     * @throws SQLException if insertion or generated-key retrieval fails
     */
    private static long insertWaypoint(Connection connection, WayPoint waypoint) throws SQLException {
        return insertWaypoint(connection, waypoint, null);
    }

    /**
     * Inserts all standard GPX waypoint fields and an optional region, then obtains the generated ID.
     *
     * @param connection active database connection
     * @param waypoint waypoint to insert
     * @param region optional region name
     * @return generated identifier
     * @throws SQLException if insertion or generated-key retrieval fails
     */
    private static long insertWaypoint(Connection connection, WayPoint waypoint, String region) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT_WAYPOINT,
                Statement.RETURN_GENERATED_KEYS)) {
            bindWaypoint(statement, waypoint, 1);
            bindNullableString(statement, 9, region);
            if (statement.executeUpdate() != 1) throw new SQLException("POI waypoint insert did not create one row");
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("POI waypoint insert returned no generated ID");
                return keys.getLong(1);
            }
        }
    }

    /**
     * Binds the eight non-ID waypoint fields in schema order.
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
        bindNullableString(statement, index++, waypoint.getName().orElse(null));
        bindNullableString(statement, index++, waypoint.getComment().orElse(null));
        bindNullableString(statement, index++, waypoint.getDescription().orElse(null));
        bindNullableString(statement, index++, waypoint.getSource().orElse(null));
        bindNullableString(statement, index++, waypoint.getSymbol().orElse(null));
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
            String jpxXml = ageMatcher.replaceAll("");
            List<WayPoint> waypoints = GPX.Reader.DEFAULT.fromString(jpxXml).getWayPoints();
            if (waypoints.size() != 1) throw new IllegalStateException("Stored GPX must contain one waypoint");
            return waypoints.getFirst().toBuilder().lat(latitude).lon(longitude).build();
        } catch (RuntimeException exception) {
            throw new RepositoryException("Failed to read stored GPX waypoint", exception);
        }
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
     * A materialized waypoint, its database-generated identifier, optional region, and repository timestamps.
     *
     * @param id database-generated record identifier
     * @param waypoint standard GPX waypoint fields supported by the repository schema
     * @param createdAt database timestamp when the record was first inserted
     * @param modifiedAt database timestamp of its most recent repository change
     * @param region optional region name assigned to the waypoint
     */
    public record Entry(long id, WayPoint waypoint, Instant createdAt, Instant modifiedAt, String region) {
        /**
         * Creates an entry without a region for source compatibility with existing callers.
         *
         * @param id database-generated record identifier
         * @param waypoint standard GPX waypoint fields supported by the repository schema
         * @param createdAt database timestamp when the record was first inserted
         * @param modifiedAt database timestamp of its most recent repository change
         */
        public Entry(long id, WayPoint waypoint, Instant createdAt, Instant modifiedAt) {
            this(id, waypoint, createdAt, modifiedAt, null);
        }
        /**
         * Validates that the identifier, waypoint, and database timestamps are present.
         *
         * @throws IllegalArgumentException if the ID is not positive
         * @throws NullPointerException if the waypoint or either timestamp is null
         */
        public Entry {
            validateId(id);
            Objects.requireNonNull(waypoint, "waypoint");
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(modifiedAt, "modifiedAt");
        }
    }

    /**
     * A named collection and its optional editorial description.
     *
     * @param name unique exact collection name
     * @param description optional description of how the collection was curated
     */
    public record CollectionInfo(String name, String description) {
        /**
         * Validates the collection's name while allowing its description to be omitted.
         *
         * @throws NullPointerException if the name is null
         * @throws IllegalArgumentException if the name is blank or exceeds 512 characters
         */
        public CollectionInfo {
            validateName(name, "collection");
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
    /**
     * The committed result of deleting catalog tags.
     *
     * @param deletedTagCount number of tag records removed
     * @param updatedEntries POIs whose tag memberships were removed
     */
    private record TagDeletion(int deletedTagCount, List<Entry> updatedEntries) { }

    /**
     * The committed result of renaming or merging a tag.
     *
     * @param renamed whether the exact source tag existed
     * @param updatedEntries POIs whose tag assignments or visible tag name changed
     */
    private record TagRename(boolean renamed, List<Entry> updatedEntries) { }

    /**
     * A tag catalog row.
     *
     * @param tagId database-generated tag identifier
     * @param name stored tag spelling
     */
    private record TagRecord(long tagId, String name) { }

    /**
     * The committed result of deleting categories.
     *
     * @param deletedCategoryCount number of category records removed
     * @param updatedEntries POIs whose category memberships were removed
     */
    private record CategoryDeletion(int deletedCategoryCount, List<Entry> updatedEntries) { }

    /**
     * The committed result of renaming or merging a category.
     *
     * @param renamed whether the exact source category existed
     * @param updatedEntries POIs whose category assignments or visible category name changed
     */
    private record CategoryRename(boolean renamed, List<Entry> updatedEntries) { }

    /**
     * A collection-backed category catalog row.
     *
     * @param collectionId database-generated collection identifier
     * @param name stored category spelling
     * @param description optional description retained for collection compatibility
     */
    private record CollectionRecord(long collectionId, String name, String description) { }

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