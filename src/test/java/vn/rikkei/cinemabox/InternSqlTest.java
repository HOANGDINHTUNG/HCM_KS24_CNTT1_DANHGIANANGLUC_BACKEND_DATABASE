package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Types;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

class InternSqlTest {

    @Test
    void longMoviesMatchSample() throws Exception {
        try (Connection connection = database(true)) {
            assertEquals(List.of(
                    List.of("Lời Hứa Năm Ấy", "DRAMA", "115"),
                    List.of("Ba Chàng Ngốc Ở Đà Lạt", "COMEDY", "110"),
                    List.of("Nụ Cười Mùa Thu", "DRAMA", "105")), rows(connection, "i1_phim_dai.sql"));
        }
    }

    @Test
    void longMoviesHandleBoundaryGenresTiesAndDuplicateTitles() throws Exception {
        try (Connection connection = database(false)) {
            fixtures(connection, """
                    INSERT INTO movies VALUES
                    (30, 'Alpha', 'COMEDY', 120, 'P', DATE '2026-01-01'),
                    (55, 'Alpha', 'COMEDY', 120, 'P', DATE '2026-01-01'),
                    (9, 'Zulu', 'DRAMA', 120, 'P', DATE '2026-01-01'),
                    (100, 'Boundary Comedy', 'COMEDY', 100, 'P', DATE '2026-01-01'),
                    (1, 'Boundary Drama', 'DRAMA', 100, 'P', DATE '2026-01-01'),
                    (77, 'Short', 'DRAMA', 99, 'P', DATE '2026-01-01'),
                    (88, 'Action', 'ACTION', 200, 'P', DATE '2026-01-01');
                    """);
            assertEquals(List.of(
                    List.of("Alpha", "COMEDY", "120"), List.of("Alpha", "COMEDY", "120"),
                    List.of("Zulu", "DRAMA", "120"), List.of("Boundary Comedy", "COMEDY", "100"),
                    List.of("Boundary Drama", "DRAMA", "100")), rows(connection, "i1_phim_dai.sql"));
        }
    }

    @Test
    void showtimesMatchSample() throws Exception {
        try (Connection connection = database(true)) {
            assertEquals(List.of(
                    List.of("Cuộc Đua Cuối Cùng", "Phòng 1", "2026-12-05 19:30:00", "110000"),
                    List.of("Hành Tinh Cát Đỏ", "Phòng 1", "2026-12-04 20:30:00", "100000"),
                    List.of("Ngôi Nhà Trong Sương", "Phòng 3", "2026-12-05 21:45:00", "90000")),
                    rows(connection, "i2_suat_theo_gia.sql"));
        }
    }

    @Test
    void showtimesIncludeBothPriceBoundsAndExcludeSoldOut() throws Exception {
        try (Connection connection = database(false)) {
            fixtures(connection, """
                    INSERT INTO movies VALUES (77, 'Film', 'DRAMA', 100, 'P', DATE '2026-01-01');
                    INSERT INTO rooms VALUES (50, 'Room', 100);
                    INSERT INTO showtimes VALUES
                    (99, 77, 50, TIMESTAMP '2026-01-01 20:00:00', 90000, 1),
                    (1, 77, 50, TIMESTAMP '2026-01-02 08:00:00', 110000, 1),
                    (88, 77, 50, TIMESTAMP '2026-01-01 10:00:00', 110000, 8),
                    (4, 77, 50, TIMESTAMP '2026-01-01 09:00:00', 89999, 5),
                    (5, 77, 50, TIMESTAMP '2026-01-01 09:00:00', 110001, 5),
                    (6, 77, 50, TIMESTAMP '2026-01-01 09:00:00', 100000, 0);
                    """);
            assertEquals(List.of(
                    List.of("Film", "Room", "2026-01-01 10:00:00", "110000"),
                    List.of("Film", "Room", "2026-01-02 08:00:00", "110000"),
                    List.of("Film", "Room", "2026-01-01 20:00:00", "90000")),
                    rows(connection, "i2_suat_theo_gia.sql"));
        }
    }

    @Test
    void cancelledBookingsMatchSample() throws Exception {
        try (Connection connection = database(true)) {
            assertEquals(List.of(
                    List.of("8", "Phạm Thu Dung", "dung.pham@example.com", "Ba Chàng Ngốc Ở Đà Lạt", "2026-11-24 13:00:00"),
                    List.of("3", "Nguyễn Văn An", "an.nguyen@example.com", "Hành Tinh Cát Đỏ", "2026-11-21 12:00:00")),
                    rows(connection, "i3_ve_da_huy.sql"));
        }
    }

    @Test
    void cancelledBookingsJoinCorrectRelationsAndSortByBookingTime() throws Exception {
        try (Connection connection = database(false)) {
            fixtures(connection, """
                    INSERT INTO movies VALUES
                    (77, 'Alpha', 'DRAMA', 100, 'P', DATE '2026-01-01'),
                    (1008, 'Beta', 'DRAMA', 100, 'P', DATE '2026-01-01');
                    INSERT INTO rooms VALUES (50, 'Room', 100);
                    INSERT INTO showtimes VALUES
                    (99, 77, 50, TIMESTAMP '2030-01-01 20:00:00', 90000, 10),
                    (2, 1008, 50, TIMESTAMP '2026-01-01 08:00:00', 90000, 10);
                    INSERT INTO customers (id, full_name, email) VALUES
                    (701, 'Alice', 'alice@example.com'), (19, 'Bob', 'bob@example.com');
                    INSERT INTO bookings (id, customer_id, showtime_id, quantity, total_amount, status, created_at) VALUES
                    (400, 701, 99, 1, 90000, 'CANCELLED', TIMESTAMP '2025-12-31 23:59:59'),
                    (7, 19, 2, 1, 90000, 'CANCELLED', TIMESTAMP '2026-01-01 00:00:00'),
                    (900, 701, 2, 1, 90000, 'CONFIRMED', TIMESTAMP '2030-01-01 12:00:00');
                    """);
            assertEquals(List.of(
                    List.of("7", "Bob", "bob@example.com", "Beta", "2026-01-01 00:00:00"),
                    List.of("400", "Alice", "alice@example.com", "Alpha", "2025-12-31 23:59:59")),
                    rows(connection, "i3_ve_da_huy.sql"));
        }
    }

    @Test
    void emptyDatabaseReturnsNoRows() throws Exception {
        try (Connection connection = database(false)) {
            for (String name : List.of("i1_phim_dai.sql", "i2_suat_theo_gia.sql", "i3_ve_da_huy.sql")) {
                assertEquals(List.of(), rows(connection, name));
            }
        }
    }

    private Connection database(boolean sample) throws Exception {
        Connection connection = DriverManager.getConnection("jdbc:h2:mem:intern_" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
        if (sample) ScriptUtils.executeSqlScript(connection, new ClassPathResource("data.sql"));
        return connection;
    }

    private void fixtures(Connection connection, String sql) {
        ScriptUtils.executeSqlScript(connection, new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)));
    }

    private List<List<String>> rows(Connection connection, String name) throws Exception {
        List<String> expectedColumns = switch (name) {
            case "i1_phim_dai.sql" -> List.of("title", "genre", "duration_min");
            case "i2_suat_theo_gia.sql" -> List.of("title", "room_name", "start_time", "price");
            default -> List.of("booking_id", "full_name", "email", "title", "created_at");
        };
        try (var statement = connection.createStatement();
             var result = statement.executeQuery(Files.readString(Path.of("sql", "intern", name)))) {
            var metadata = result.getMetaData();
            List<String> columns = new ArrayList<>();
            for (int i = 1; i <= metadata.getColumnCount(); i++) {
                columns.add(metadata.getColumnLabel(i).toLowerCase(Locale.ROOT));
            }
            assertEquals(expectedColumns, columns);
            List<List<String>> rows = new ArrayList<>();
            while (result.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                    row.add(metadata.getColumnType(i) == Types.TIMESTAMP
                            ? result.getTimestamp(i).toLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                            : result.getString(i));
                }
                rows.add(row);
            }
            return rows;
        }
    }
}
