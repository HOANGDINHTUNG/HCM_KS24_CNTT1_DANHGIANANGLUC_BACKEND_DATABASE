package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class BookingDetailApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @ValueSource(longs = {1, 3, 8, 11, 15})
    void detailMatchesBookingRelationsWithoutAnOpenTestTransaction(long id) throws Exception {
        var expected = jdbc.queryForMap("""
                SELECT b.id, c.full_name, m.title, s.start_time, b.quantity, b.total_amount, b.status
                FROM bookings b
                JOIN customers c ON c.id = b.customer_id
                JOIN showtimes s ON s.id = b.showtime_id
                JOIN movies m ON m.id = s.movie_id
                WHERE b.id = ?
                """, id);
        JsonNode response = mapper.readTree(mvc.perform(get("/api/bookings/{id}", id))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        Set<String> fields = new HashSet<>();
        response.fieldNames().forEachRemaining(fields::add);
        assertEquals(Set.of("id", "customerName", "movieTitle", "startTime", "quantity", "totalAmount", "status"), fields);
        assertEquals(id, response.get("id").asLong());
        assertEquals(expected.get("full_name"), response.get("customerName").asText());
        assertEquals(expected.get("title"), response.get("movieTitle").asText());
        String start = ((Timestamp) expected.get("start_time")).toLocalDateTime()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"));
        assertEquals(start, response.get("startTime").asText());
        assertEquals(((Number) expected.get("quantity")).intValue(), response.get("quantity").asInt());
        assertEquals(((Number) expected.get("total_amount")).longValue(), response.get("totalAmount").asLong());
        assertEquals(expected.get("status"), response.get("status").asText());
    }

    @Test
    void cancelledBookingInExampleCanBeRead() throws Exception {
        mvc.perform(get("/api/bookings/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(3))
                .andExpect(jsonPath("$.customerName").value("Nguyễn Văn An"))
                .andExpect(jsonPath("$.movieTitle").value("Hành Tinh Cát Đỏ"))
                .andExpect(jsonPath("$.startTime").value("2026-12-04T20:30:00"))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(180000))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void startTimeUsesShowtimeAndOmitsFractionalSeconds() throws Exception {
        long id = 7654321;
        try {
            jdbc.update("""
                    INSERT INTO showtimes (id, movie_id, room_id, start_time, price, available_seats)
                    VALUES (?, 1, 1, TIMESTAMP '2026-12-04 00:00:00.123456', 90000, 10)
                    """, id);
            jdbc.update("""
                    INSERT INTO bookings (id, customer_id, showtime_id, quantity, total_amount, status, payment_ref, created_at)
                    VALUES (?, 2, ?, 7, 630000, 'CONFIRMED', 'PAY-READ-TEST', TIMESTAMP '2030-01-01 18:00:00')
                    """, id, id);
            mvc.perform(get("/api/bookings/{id}", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.startTime").value("2026-12-04T00:00:00"))
                    .andExpect(jsonPath("$.quantity").value(7))
                    .andExpect(jsonPath("$.totalAmount").value(630000));
        } finally {
            jdbc.update("DELETE FROM bookings WHERE id = ?", id);
            jdbc.update("DELETE FROM showtimes WHERE id = ?", id);
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MAX_VALUE})
    void missingBookingReturnsCommonNotFound(long id) throws Exception {
        JsonNode response = mapper.readTree(mvc.perform(get("/api/bookings/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/api/bookings/" + id))
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals(6, response.size());
        assertTrue(response.get("details").isArray());
        assertEquals(0, response.get("details").size());
        assertFalse(response.get("message").asText().isBlank());
        assertTrue(response.get("timestamp").isTextual());
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "9223372036854775808"})
    void invalidIdDoesNotBecomeServerError(String id) throws Exception {
        mvc.perform(get("/api/bookings/" + id))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }
}
