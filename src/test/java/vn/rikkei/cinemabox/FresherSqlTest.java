package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

class FresherSqlTest {

    @Test
    void promotionsAcceptBoundariesAndDefaultValues() throws Exception {
        try (Connection connection = database()) {
            schema(connection);
            execute(connection, "INSERT INTO movies VALUES (93, 'Film', 'DRAMA', 100, 'P', DATE '2026-01-01')");
            script(connection, "f1_promotions.sql");
            execute(connection, """
                    INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to)
                    VALUES ('MIN', 1, NULL, DATE '2026-01-01', DATE '2026-01-01'),
                           ('MAX', 50, 93, DATE '2026-01-01', DATE '2026-12-31')
                    """);
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT * FROM promotions ORDER BY id")) {
                assertTrue(rows.next());
                long firstId = rows.getLong("id");
                assertTrue(firstId > 0);
                assertEquals(1, rows.getInt("discount_percent"));
                assertNull(rows.getObject("movie_id"));
                assertNotNull(rows.getTimestamp("created_at"));
                assertTrue(rows.next());
                assertTrue(rows.getLong("id") > firstId);
                assertEquals(50, rows.getInt("discount_percent"));
                assertEquals(93, rows.getLong("movie_id"));
                assertNotNull(rows.getTimestamp("created_at"));
                assertFalse(rows.next());
            }
        }
    }

    @Test
    void promotionsRejectInvalidDataAtDatabaseLevel() throws Exception {
        try (Connection connection = database()) {
            schema(connection);
            script(connection, "f1_promotions.sql");
            execute(connection, """
                    INSERT INTO promotions (code, discount_percent, valid_from, valid_to)
                    VALUES ('EXISTING', 10, DATE '2026-01-01', DATE '2026-12-31')
                    """);
            String insert = "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES ";
            List<String> invalid = List.of(
                    "(NULL, 10, NULL, '2026-01-01', '2026-12-31')",
                    "('EXISTING', 10, NULL, '2026-01-01', '2026-12-31')",
                    "('123456789012345678901', 10, NULL, '2026-01-01', '2026-12-31')",
                    "('NO_DISCOUNT', NULL, NULL, '2026-01-01', '2026-12-31')",
                    "('ZERO', 0, NULL, '2026-01-01', '2026-12-31')",
                    "('OVER_MAX', 51, NULL, '2026-01-01', '2026-12-31')",
                    "('BAD_MOVIE', 10, 99999, '2026-01-01', '2026-12-31')",
                    "('NO_START', 10, NULL, NULL, '2026-12-31')",
                    "('NO_END', 10, NULL, '2026-01-01', NULL)",
                    "('REVERSED', 10, NULL, '2026-02-01', '2026-01-31')");
            for (String values : invalid) {
                assertThrows(SQLException.class, () -> execute(connection, insert + values), values);
            }
            assertThrows(SQLException.class, () -> execute(connection, """
                    INSERT INTO promotions (code, discount_percent, valid_from, valid_to, created_at)
                    VALUES ('NO_CREATED', 10, DATE '2026-01-01', DATE '2026-12-31', NULL)
                    """));
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT COUNT(*) FROM promotions")) {
                assertTrue(rows.next());
                assertEquals(1, rows.getLong(1));
            }
        }
    }

    @Test
    void revenueMatchesSampleData() throws Exception {
        try (Connection connection = database()) {
            schema(connection);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("data.sql"));
            assertEquals(List.of(
                    List.of("Phòng IMAX", "4", "1254000"),
                    List.of("Phòng 1", "4", "1090000"),
                    List.of("Phòng 3", "3", "451500"),
                    List.of("Phòng 2", "3", "415000")),
                    query(connection, "f2_doanh_thu_theo_phong.sql",
                            List.of("room_name", "so_suat", "doanh_thu")));
        }
    }

    @Test
    void revenueIncludesEmptyRoomsAndCountsEachShowtimeOnce() throws Exception {
        try (Connection connection = database()) {
            schema(connection);
            execute(connection, "INSERT INTO movies VALUES (77, 'Film', 'DRAMA', 100, 'P', DATE '2026-01-01')");
            execute(connection, "INSERT INTO rooms VALUES (50, 'Delta', 100), (3, 'Beta', 100), (90, 'Alpha', 100), (19, 'Empty', 100)");
            execute(connection, """
                    INSERT INTO showtimes VALUES
                    (101, 77, 50, TIMESTAMP '2026-01-01 10:00:00', 100, 90),
                    (2, 77, 50, TIMESTAMP '2026-01-01 12:00:00', 100, 90),
                    (700, 77, 3, TIMESTAMP '2026-01-01 14:00:00', 100, 90),
                    (9, 77, 90, TIMESTAMP '2026-01-01 16:00:00', 100, 90)
                    """);
            execute(connection, "INSERT INTO customers (id, full_name, email) VALUES (88, 'Customer', 'revenue@example.com')");
            execute(connection, """
                    INSERT INTO bookings (customer_id, showtime_id, quantity, total_amount, status) VALUES
                    (88, 101, 1, 100, 'CONFIRMED'), (88, 101, 1, 100, 'CONFIRMED'),
                    (88, 2, 1, 50, 'CONFIRMED'), (88, 700, 1, 250, 'CONFIRMED'),
                    (88, 101, 1, 999999, 'CANCELLED'), (88, 9, 1, 999999, 'CANCELLED')
                    """);
            assertEquals(List.of(
                    List.of("Beta", "1", "250"), List.of("Delta", "2", "250"),
                    List.of("Alpha", "1", "0"), List.of("Empty", "0", "0")),
                    query(connection, "f2_doanh_thu_theo_phong.sql",
                            List.of("room_name", "so_suat", "doanh_thu")));
        }
    }

    @Test
    void bestSellingMoviesMatchSampleData() throws Exception {
        try (Connection connection = database()) {
            schema(connection);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("data.sql"));
            assertEquals(List.of(
                    List.of("Biệt Đội Sấm Sét", "3", "9"),
                    List.of("Hành Tinh Cát Đỏ", "2", "8"),
                    List.of("Nụ Cười Mùa Thu", "2", "3")),
                    query(connection, "f3_phim_ban_chay.sql",
                            List.of("title", "so_luot_dat", "tong_ve")));
        }
    }

    @Test
    void bestSellingMoviesCountBookingsAndKeepDifferentMoviesSeparate() throws Exception {
        try (Connection connection = database()) {
            schema(connection);
            execute(connection, """
                    INSERT INTO movies VALUES
                    (77, 'Beta', 'DRAMA', 100, 'P', DATE '2026-01-01'),
                    (1008, 'Alpha', 'DRAMA', 100, 'P', DATE '2026-01-01'),
                    (19, 'Solo', 'DRAMA', 100, 'P', DATE '2026-01-01'),
                    (90, 'No Sales', 'DRAMA', 100, 'P', DATE '2026-01-01'),
                    (400, 'Twin', 'DRAMA', 100, 'P', DATE '2026-01-01'),
                    (401, 'Twin', 'DRAMA', 100, 'P', DATE '2026-01-01')
                    """);
            execute(connection, "INSERT INTO rooms VALUES (3, 'Room', 100)");
            execute(connection, """
                    INSERT INTO showtimes VALUES
                    (101, 77, 3, TIMESTAMP '2026-01-01 10:00:00', 90000, 90),
                    (2, 77, 3, TIMESTAMP '2026-01-01 12:00:00', 90000, 90),
                    (700, 1008, 3, TIMESTAMP '2026-01-01 14:00:00', 90000, 90),
                    (9, 19, 3, TIMESTAMP '2026-01-01 16:00:00', 90000, 90),
                    (11, 400, 3, TIMESTAMP '2026-01-01 18:00:00', 90000, 90),
                    (12, 401, 3, TIMESTAMP '2026-01-01 20:00:00', 90000, 90)
                    """);
            execute(connection, "INSERT INTO customers (id, full_name, email) VALUES (88, 'Customer', 'movies@example.com')");
            execute(connection, """
                    INSERT INTO bookings (customer_id, showtime_id, quantity, total_amount, status) VALUES
                    (88, 101, 1, 90000, 'CONFIRMED'), (88, 2, 4, 360000, 'CONFIRMED'),
                    (88, 101, 8, 720000, 'CANCELLED'),
                    (88, 700, 3, 270000, 'CONFIRMED'), (88, 700, 2, 180000, 'CONFIRMED'),
                    (88, 9, 8, 720000, 'CONFIRMED'),
                    (88, 11, 2, 180000, 'CONFIRMED'), (88, 12, 3, 270000, 'CONFIRMED')
                    """);
            assertEquals(List.of(List.of("Alpha", "2", "5"), List.of("Beta", "2", "5")),
                    query(connection, "f3_phim_ban_chay.sql",
                            List.of("title", "so_luot_dat", "tong_ve")));
        }
    }

    private List<List<String>> query(Connection connection, String name, List<String> expectedColumns) throws Exception {
        String sql = Files.readString(Path.of("sql", "fresher", name));
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            var metadata = rows.getMetaData();
            List<String> columns = new ArrayList<>();
            for (int i = 1; i <= metadata.getColumnCount(); i++) {
                columns.add(metadata.getColumnLabel(i).toLowerCase(Locale.ROOT));
            }
            assertEquals(expectedColumns, columns);
            List<List<String>> result = new ArrayList<>();
            while (rows.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                    row.add(rows.getString(i));
                }
                result.add(row);
            }
            return result;
        }
    }

    private Connection database() throws SQLException {
        return DriverManager.getConnection("jdbc:h2:mem:fresher_" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
    }

    private void schema(Connection connection) {
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
    }

    private void script(Connection connection, String name) {
        ScriptUtils.executeSqlScript(connection,
                new FileSystemResource(Path.of("sql", "fresher", name)));
    }

    private void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }
}
