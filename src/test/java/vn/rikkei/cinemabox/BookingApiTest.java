package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    private long movieId;
    private long roomId;
    private long standardId;
    private long goldId;
    private final List<Long> showtimes = new ArrayList<>();

    @BeforeEach
    void prepareFixtures() {
        movieId = insert("INSERT INTO movies (title, genre, duration_min, age_rating, release_date) VALUES ('Booking test', 'DRAMA', 100, 'P', DATE '2026-01-01')");
        roomId = insert("INSERT INTO rooms (name, total_seats) VALUES (?, 1000)", "Test-" + UUID.randomUUID());
        standardId = insert("INSERT INTO customers (full_name, email, member_level) VALUES ('Standard test', ?, 'STANDARD')", UUID.randomUUID() + "@example.com");
        goldId = insert("INSERT INTO customers (full_name, email, member_level) VALUES ('Gold test', ?, 'GOLD')", UUID.randomUUID() + "@example.com");
    }

    @AfterEach
    void removeFixtures() {
        jdbc.update("DELETE FROM bookings WHERE customer_id IN (?, ?)", standardId, goldId);
        for (Long id : showtimes) jdbc.update("DELETE FROM showtimes WHERE id = ?", id);
        jdbc.update("DELETE FROM customers WHERE id IN (?, ?)", standardId, goldId);
        jdbc.update("DELETE FROM rooms WHERE id = ?", roomId);
        jdbc.update("DELETE FROM movies WHERE id = ?", movieId);
    }

    @Test
    void standardBookingPersistsPaymentAndDeductsSeats() throws Exception {
        long showtime = showtime(90001, 10);
        JsonNode result = book(standardId, showtime, 2);
        Set<String> fields = new HashSet<>();
        result.fieldNames().forEachRemaining(fields::add);
        assertEquals(Set.of("id", "customerId", "showtimeId", "quantity", "totalAmount", "status", "paymentRef", "createdAt"), fields);
        assertEquals(standardId, result.get("customerId").asLong());
        assertEquals(showtime, result.get("showtimeId").asLong());
        assertEquals(2, result.get("quantity").asInt());
        assertEquals(180002, result.get("totalAmount").asLong());
        assertEquals("CONFIRMED", result.get("status").asText());
        assertTrue(result.get("paymentRef").asText().matches("PAY-[A-F0-9]{8}"));
        assertTrue(result.get("createdAt").asText().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}"));
        var stored = jdbc.queryForMap("SELECT * FROM bookings WHERE id = ?", result.get("id").asLong());
        assertEquals(result.get("paymentRef").asText(), stored.get("payment_ref"));
        assertEquals(180002L, ((Number) stored.get("total_amount")).longValue());
        assertEquals(8, seats(showtime));
        mvc.perform(get("/api/bookings/{id}", result.get("id").asLong()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.quantity").value(2));
        invariant(showtime, 10);
    }

    @ParameterizedTest
    @CsvSource({"100001,3,255002", "1,1,0", "99999,8,679993"})
    void goldDiscountRoundsDown(long price, int quantity, long expected) throws Exception {
        long showtime = showtime(price, 10);
        assertEquals(expected, book(goldId, showtime, quantity).get("totalAmount").asLong());
        invariant(showtime, 10);
    }

    @Test
    void gatewayReceivesDiscountedAmount() throws Exception {
        long showtime = showtime(210000, 8);
        assertEquals(892500, book(goldId, showtime, 5).get("totalAmount").asLong());
        invariant(showtime, 8);
    }

    @Test
    void gatewayAcceptsExactlyItsLimit() throws Exception {
        long showtime = showtime(250000, 8);
        assertEquals(1000000, book(standardId, showtime, 4).get("totalAmount").asLong());
        invariant(showtime, 8);
    }

    @Test
    void paymentFailureRollsBackFlushedSeatsAndLeavesNoBooking() throws Exception {
        long showtime = showtime(250000, 20);
        error(perform(call(standardId, showtime, 5)), 402, "PAYMENT_FAILED", "/api/bookings");
        assertEquals(20, seats(showtime));
        assertEquals(0, bookingCount(showtime));
        book(standardId, showtime, 4);
        assertEquals(16, seats(showtime));
        invariant(showtime, 20);
    }

    @Test
    void insufficientSeatsDoNotChangeDataOrReachPayment() throws Exception {
        long showtime = showtime(250000, 4);
        error(perform(call(standardId, showtime, 5)), 409, "NOT_ENOUGH_SEATS", "/api/bookings");
        assertEquals(4, seats(showtime));
        assertEquals(0, bookingCount(showtime));
        book(standardId, showtime, 4);
        invariant(showtime, 4);
    }

    @Test
    void exactlyRemainingSeatsCanBeBooked() throws Exception {
        long showtime = showtime(90000, 8);
        book(standardId, showtime, 8);
        error(perform(call(standardId, showtime, 1)), 409, "NOT_ENOUGH_SEATS", "/api/bookings");
        assertEquals(0, seats(showtime));
        assertEquals(1, bookingCount(showtime));
        invariant(showtime, 8);
    }

    @ParameterizedTest
    @MethodSource("invalidFields")
    void invalidFieldsDoNotCreateBookings(String field, Integer value) throws Exception {
        long showtime = showtime(90000, 10);
        ObjectNode body = request(standardId, showtime, 1);
        if (value == null) body.putNull(field); else body.put(field, value);
        Outcome result = perform(new Call("/api/bookings", body));
        error(result, 400, "VALIDATION_FAILED", "/api/bookings");
        assertTrue(result.body().get("details").findValuesAsText("field").contains(field));
        assertEquals(0, bookingCount(showtime));
        invariant(showtime, 10);
    }

    static Stream<Arguments> invalidFields() {
        return Stream.of(Arguments.of("customerId", null), Arguments.of("showtimeId", null),
                Arguments.of("quantity", null), Arguments.of("quantity", -1),
                Arguments.of("quantity", 0), Arguments.of("quantity", 9));
    }

    @ParameterizedTest
    @ValueSource(strings = {"customerId", "showtimeId", "quantity"})
    void requiredFieldsCannotBeOmitted(String field) throws Exception {
        long showtime = showtime(90000, 10);
        ObjectNode body = request(standardId, showtime, 1);
        body.remove(field);
        Outcome result = perform(new Call("/api/bookings", body));
        error(result, 400, "VALIDATION_FAILED", "/api/bookings");
        assertTrue(result.body().get("details").findValuesAsText("field").contains(field));
        assertEquals(0, bookingCount(showtime));
        invariant(showtime, 10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"customerId", "showtimeId"})
    void unknownRecordsReturnNotFoundWithoutChanges(String field) throws Exception {
        long showtime = showtime(90000, 10);
        ObjectNode body = request(standardId, showtime, 1).put(field, Long.MAX_VALUE);
        error(perform(new Call("/api/bookings", body)), 404, "NOT_FOUND", "/api/bookings");
        assertEquals(0, bookingCount(showtime));
        invariant(showtime, 10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{", "[]", "{\"customerId\":{},\"showtimeId\":1,\"quantity\":1}",
            "{\"customerId\":1,\"showtimeId\":1,\"quantity\":1.5}",
            "{\"customerId\":1.5,\"showtimeId\":1,\"quantity\":1}",
            "{\"customerId\":1,\"showtimeId\":1,\"quantity\":\"many\"}",
            "{\"customerId\":1,\"showtimeId\":1,\"quantity\":2147483648}"})
    void malformedInputReturnsBadRequest(String body) throws Exception {
        var response = mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
        error(new Outcome(response.getStatus(), mapper.readTree(response.getContentAsByteArray())),
                400, "BAD_REQUEST", "/api/bookings");
    }

    @Test
    void databaseRejectsNegativeSeats() {
        long showtime = showtime(90000, 3);
        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE showtimes SET available_seats = -1 WHERE id = ?", showtime));
        assertEquals(3, seats(showtime));
    }

    @Test
    void cancellationRestoresSeatsOnlyOnce() throws Exception {
        long showtime = showtime(90000, 10);
        JsonNode created = book(standardId, showtime, 3);
        String path = "/api/bookings/" + created.get("id").asLong() + "/cancel";
        Outcome cancelled = perform(new Call(path, null));
        assertEquals(200, cancelled.status(), cancelled.body().toString());
        ObjectNode expected = created.deepCopy();
        expected.put("status", "CANCELLED");
        assertEquals(expected, cancelled.body());
        assertEquals(10, seats(showtime));
        error(perform(new Call(path, null)), 409, "INVALID_STATE", path);
        assertEquals(10, seats(showtime));
        mvc.perform(get("/api/bookings/{id}", created.get("id").asLong()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        invariant(showtime, 10);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MAX_VALUE})
    void cancellingUnknownBookingReturnsNotFound(long id) throws Exception {
        String path = "/api/bookings/" + id + "/cancel";
        error(perform(new Call(path, null)), 404, "NOT_FOUND", path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "9223372036854775808"})
    void cancellingInvalidIdReturnsBadRequest(String id) throws Exception {
        String path = "/api/bookings/" + id + "/cancel";
        error(perform(new Call(path, null)), 400, "BAD_REQUEST", path);
    }

    @Test
    void concurrentBookingsSellExactlyAvailableSeats() throws Exception {
        long showtime = showtime(90000, 12);
        List<Call> calls = new ArrayList<>();
        for (int i = 0; i < 24; i++) calls.add(call(standardId, showtime, 1));
        List<Outcome> results = parallel(calls);
        assertEquals(12, results.stream().filter(result -> result.status() == 201).count());
        for (Outcome result : results) {
            if (result.status() != 201) error(result, 409, "NOT_ENOUGH_SEATS", "/api/bookings");
        }
        assertEquals(0, seats(showtime));
        assertEquals(12, bookingCount(showtime));
        invariant(showtime, 12);
    }

    @Test
    void twoHundredConcurrentRequestsCannotOversell() throws Exception {
        long showtime = showtime(90000, 40);
        List<Call> calls = new ArrayList<>();
        for (int i = 0; i < 200; i++) calls.add(call(standardId, showtime, 1));
        List<Outcome> results = parallel(calls);
        assertEquals(40, results.stream().filter(result -> result.status() == 201).count());
        for (Outcome result : results) {
            if (result.status() != 201) error(result, 409, "NOT_ENOUGH_SEATS", "/api/bookings");
        }
        assertEquals(0, seats(showtime));
        assertEquals(40, bookingCount(showtime));
        invariant(showtime, 40);
    }

    @Test
    void concurrentBookingsForTwoShowtimesKeepSeparateTotals() throws Exception {
        long first = showtime(90000, 6);
        long second = showtime(100000, 7);
        List<Call> calls = new ArrayList<>();
        for (int i = 0; i < 12; i++) calls.add(call(standardId, first, 1));
        for (int i = 0; i < 14; i++) calls.add(call(goldId, second, 1));
        List<Outcome> results = parallel(calls);
        assertEquals(13, results.stream().filter(result -> result.status() == 201).count());
        for (Outcome result : results) {
            if (result.status() != 201) error(result, 409, "NOT_ENOUGH_SEATS", "/api/bookings");
        }
        assertEquals(0, seats(first));
        assertEquals(0, seats(second));
        invariant(first, 6);
        invariant(second, 7);
    }

    @Test
    void concurrentPaymentFailuresRollbackWhileValidRequestsStillSucceed() throws Exception {
        long showtime = showtime(250000, 32);
        List<Call> calls = new ArrayList<>();
        for (int i = 0; i < 10; i++) calls.add(call(standardId, showtime, 1));
        for (int i = 0; i < 8; i++) calls.add(call(standardId, showtime, 5));
        List<Outcome> results = parallel(calls);
        for (int i = 0; i < 10; i++) assertEquals(201, results.get(i).status(), results.get(i).body().toString());
        for (int i = 10; i < 18; i++) error(results.get(i), 402, "PAYMENT_FAILED", "/api/bookings");
        assertEquals(22, seats(showtime));
        assertEquals(10, bookingCount(showtime));
        invariant(showtime, 32);
    }

    @Test
    void mixedPaymentFailuresAndExhaustedSeatsPreserveInvariant() throws Exception {
        long showtime = showtime(250000, 10);
        List<Call> calls = new ArrayList<>();
        for (int i = 0; i < 20; i++) calls.add(call(standardId, showtime, 1));
        for (int i = 0; i < 10; i++) calls.add(call(standardId, showtime, 5));
        List<Outcome> results = parallel(calls);
        assertEquals(10, results.stream().filter(result -> result.status() == 201).count());
        for (int i = 0; i < results.size(); i++) {
            Outcome result = results.get(i);
            if (i < 20 && result.status() == 201) continue;
            if (i >= 20 && result.status() == 402) error(result, 402, "PAYMENT_FAILED", "/api/bookings");
            else error(result, 409, "NOT_ENOUGH_SEATS", "/api/bookings");
        }
        assertEquals(0, seats(showtime));
        invariant(showtime, 10);
    }

    @Test
    void concurrentCancellationsReturnSeatsOnce() throws Exception {
        long showtime = showtime(90000, 10);
        long booking = book(standardId, showtime, 4).get("id").asLong();
        String path = "/api/bookings/" + booking + "/cancel";
        List<Call> calls = new ArrayList<>();
        for (int i = 0; i < 12; i++) calls.add(new Call(path, null));
        List<Outcome> results = parallel(calls);
        assertEquals(1, results.stream().filter(result -> result.status() == 200).count());
        for (Outcome result : results) {
            if (result.status() != 200) error(result, 409, "INVALID_STATE", path);
        }
        assertEquals(10, seats(showtime));
        invariant(showtime, 10);
    }

    @Test
    void cancellationAndNewBookingsCanRunTogether() throws Exception {
        long showtime = showtime(90000, 10);
        long booking = book(standardId, showtime, 4).get("id").asLong();
        List<Call> calls = new ArrayList<>();
        calls.add(new Call("/api/bookings/" + booking + "/cancel", null));
        for (int i = 0; i < 16; i++) calls.add(call(standardId, showtime, 1));
        List<Outcome> results = parallel(calls);
        assertEquals(200, results.get(0).status(), results.get(0).body().toString());
        for (int i = 1; i < results.size(); i++) {
            Outcome result = results.get(i);
            if (result.status() != 201) error(result, 409, "NOT_ENOUGH_SEATS", "/api/bookings");
        }
        invariant(showtime, 10);
    }

    private long insert(String sql, Object... values) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, new String[]{"id"});
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    private long showtime(long price, int seats) {
        long id = insert("INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) VALUES (?, ?, TIMESTAMP '2026-12-10 20:00:00', ?, ?)",
                movieId, roomId, price, seats);
        showtimes.add(id);
        return id;
    }

    private int seats(long showtime) {
        return jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtime);
    }

    private long bookingCount(long showtime) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bookings WHERE showtime_id = ?", Long.class, showtime);
    }

    private void invariant(long showtime, int budget) {
        long confirmed = jdbc.queryForObject("SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'", Long.class, showtime);
        assertTrue(seats(showtime) >= 0);
        assertEquals(budget, seats(showtime) + confirmed);
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' AND (payment_ref IS NULL OR TRIM(payment_ref) = '')", Long.class, showtime));
    }

    private ObjectNode request(long customer, long showtime, int quantity) {
        return mapper.createObjectNode().put("customerId", customer).put("showtimeId", showtime).put("quantity", quantity);
    }

    private Call call(long customer, long showtime, int quantity) {
        return new Call("/api/bookings", request(customer, showtime, quantity));
    }

    private JsonNode book(long customer, long showtime, int quantity) throws Exception {
        Outcome result = perform(call(customer, showtime, quantity));
        assertEquals(201, result.status(), result.body().toString());
        return result.body();
    }

    private Outcome perform(Call call) throws Exception {
        var request = post(call.path());
        if (call.body() != null) request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(call.body()));
        var response = mvc.perform(request).andReturn().getResponse();
        return new Outcome(response.getStatus(), mapper.readTree(response.getContentAsByteArray()));
    }

    private void error(Outcome result, int expectedStatus, String code, String path) {
        assertEquals(expectedStatus, result.status(), result.body().toString());
        assertEquals(6, result.body().size());
        assertEquals(expectedStatus, result.body().get("status").asInt());
        assertEquals(code, result.body().get("error").asText());
        assertEquals(path, result.body().get("path").asText());
        assertFalse(result.body().get("message").asText().isBlank());
        assertTrue(result.body().get("timestamp").isTextual());
        assertTrue(result.body().get("details").isArray());
    }

    private List<Outcome> parallel(List<Call> calls) throws Exception {
        var pool = Executors.newFixedThreadPool(Math.min(200, calls.size()));
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (Call call : calls) {
                futures.add(pool.submit(() -> {
                    if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                    return perform(call);
                }));
            }
            start.countDown();
            List<Outcome> results = new ArrayList<>();
            for (Future<Outcome> future : futures) results.add(future.get(90, TimeUnit.SECONDS));
            return results;
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private record Call(String path, JsonNode body) {}
    private record Outcome(int status, JsonNode body) {}
}
