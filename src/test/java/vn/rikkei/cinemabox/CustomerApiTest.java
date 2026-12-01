package vn.rikkei.cinemabox;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CustomerApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private CustomerRepository customers;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void createUsesDefaultsAndCanBeReadBack() throws Exception {
        long before = customers.count();
        ObjectNode request = request();
        JsonNode response = mapper.readTree(create(request).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals(6, response.size());
        assertTrue(response.get("id").asLong() > 0);
        assertEquals(request.get("fullName").asText(), response.get("fullName").asText());
        assertEquals(request.get("email").asText(), response.get("email").asText());
        assertTrue(response.get("phone").isNull());
        assertEquals("STANDARD", response.get("memberLevel").asText());
        assertTrue(response.get("createdAt").asText().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}"));
        assertEquals(before + 1, customers.count());
        long id = response.get("id").asLong();
        JsonNode fetched = mapper.readTree(mvc.perform(get("/api/customers/{id}", id))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertEquals(response, fetched);
        assertEquals("STANDARD", customers.findById(id).orElseThrow().getMemberLevel());
    }

    @Test
    void createAcceptsMaximumLengthsPhoneAndGold() throws Exception {
        ObjectNode request = request().put("fullName", "T".repeat(100))
                .put("email", "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(21))
                .put("phone", "0123456789").put("memberLevel", "GOLD");
        create(request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.fullName").value(request.get("fullName").asText()))
                .andExpect(jsonPath("$.email").value(request.get("email").asText()))
                .andExpect(jsonPath("$.phone").value("0123456789"))
                .andExpect(jsonPath("$.memberLevel").value("GOLD"));
    }

    @Test
    void optionalFieldsMayBeNull() throws Exception {
        create(request().putNull("phone").putNull("memberLevel"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.memberLevel").value("STANDARD"));
    }

    @ParameterizedTest
    @MethodSource("invalidFields")
    void invalidFieldsReturnDetailsWithoutSaving(String field, String value) throws Exception {
        long before = customers.count();
        ObjectNode request = request();
        if (value == null) {
            request.putNull(field);
        } else {
            request.put(field, value);
        }
        error(create(request), 400, "VALIDATION_FAILED", "/api/customers")
                .andExpect(jsonPath("$.details[*].field", hasItem(field)));
        assertEquals(before, customers.count());
    }

    static Stream<Arguments> invalidFields() {
        return Stream.of(
                Arguments.of("fullName", null), Arguments.of("fullName", ""),
                Arguments.of("fullName", "   "), Arguments.of("fullName", "a".repeat(101)),
                Arguments.of("email", null), Arguments.of("email", ""),
                Arguments.of("email", "invalid-email"), Arguments.of("email", "a".repeat(151)),
                Arguments.of("phone", ""), Arguments.of("phone", "1234567890"),
                Arguments.of("phone", "012345678"), Arguments.of("phone", "01234567890"),
                Arguments.of("phone", "0abcdefghi"), Arguments.of("phone", "０１２３４５６７８９"),
                Arguments.of("memberLevel", "VIP"), Arguments.of("memberLevel", "gold"),
                Arguments.of("memberLevel", ""), Arguments.of("memberLevel", " "));
    }

    @Test
    void missingRequiredFieldsAreBothReported() throws Exception {
        long before = customers.count();
        error(create(mapper.createObjectNode()), 400, "VALIDATION_FAILED", "/api/customers")
                .andExpect(jsonPath("$.details[*].field", hasItem("fullName")))
                .andExpect(jsonPath("$.details[*].field", hasItem("email")));
        assertEquals(before, customers.count());
    }

    @Test
    void duplicateEmailReturnsConflictWithoutSaving() throws Exception {
        String email = customers.findAll().get(0).getEmail();
        long before = customers.count();
        error(create(request().put("email", email)), 409, "CONFLICT", "/api/customers");
        assertEquals(before, customers.count());
    }

    @Test
    void detailReturnsOnlyCustomerFields() throws Exception {
        Customer customer = customers.findAll().get(0);
        JsonNode response = mapper.readTree(mvc.perform(get("/api/customers/{id}", customer.getId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertEquals(6, response.size());
        assertEquals(customer.getId().longValue(), response.get("id").asLong());
        assertEquals(customer.getFullName(), response.get("fullName").asText());
        assertEquals(customer.getEmail(), response.get("email").asText());
        assertEquals(customer.getMemberLevel(), response.get("memberLevel").asText());
    }

    @Test
    void missingCustomerReturnsNotFound() throws Exception {
        error(mvc.perform(get("/api/customers/{id}", Long.MAX_VALUE)), 404, "NOT_FOUND",
                "/api/customers/" + Long.MAX_VALUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "9223372036854775808"})
    void invalidIdReturnsBadRequest(String id) throws Exception {
        error(mvc.perform(get("/api/customers/" + id)), 400, "BAD_REQUEST", "/api/customers/" + id);
    }

    @Test
    void pagesUseDefaultsAndNewestCustomersFirst() throws Exception {
        assertPage(get("/api/customers"), 0, 5);
        assertPage(get("/api/customers").param("page", "0").param("size", "20"), 0, 20);
        assertPage(get("/api/customers").param("page", "0").param("size", "1"), 0, 1);
    }

    @Test
    void lastAndOutOfRangePagesKeepCorrectTotals() throws Exception {
        int lastPage = (int) ((customers.count() - 1) / 3);
        assertPage(get("/api/customers").param("page", Integer.toString(lastPage)).param("size", "3"), lastPage, 3);
        assertPage(get("/api/customers").param("page", "9999").param("size", "3"), 9999, 3);
        assertPage(get("/api/customers").param("page", Integer.toString(Integer.MAX_VALUE)).param("size", "20"),
                Integer.MAX_VALUE, 20);
    }

    @Test
    void emptyListReturnsZeroTotals() throws Exception {
        jdbc.update("DELETE FROM bookings");
        jdbc.update("DELETE FROM customers");
        assertPage(get("/api/customers"), 0, 5);
    }

    @ParameterizedTest
    @MethodSource("invalidPageParameters")
    void invalidPaginationReturnsBadRequest(String parameter, String value) throws Exception {
        error(mvc.perform(get("/api/customers").param(parameter, value)),
                400, "BAD_REQUEST", "/api/customers");
    }

    static Stream<Arguments> invalidPageParameters() {
        return Stream.of(
                Arguments.of("page", "-1"), Arguments.of("page", "abc"),
                Arguments.of("page", "1.5"), Arguments.of("page", "2147483648"), Arguments.of("page", ""),
                Arguments.of("size", "0"), Arguments.of("size", "21"), Arguments.of("size", "-1"),
                Arguments.of("size", "abc"), Arguments.of("size", "1.5"),
                Arguments.of("size", "2147483648"), Arguments.of("size", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{", "[]", "{\"fullName\":{\"value\":1}}"})
    void malformedBodiesReturnBadRequestWithoutSaving(String body) throws Exception {
        long before = customers.count();
        error(mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(body)),
                400, "BAD_REQUEST", "/api/customers");
        assertEquals(before, customers.count());
    }

    @Test
    void nonJsonBodyReturnsBadRequest() throws Exception {
        error(mvc.perform(post("/api/customers").contentType(MediaType.TEXT_PLAIN).content("customer")),
                400, "BAD_REQUEST", "/api/customers");
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentRequestsCannotCreateDuplicateEmails() throws Exception {
        ObjectNode request = request();
        String email = request.get("email").asText();
        byte[] body = mapper.writeValueAsBytes(request);
        var pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                    return mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(body))
                            .andReturn().getResponse().getStatus();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<Integer> responses = new ArrayList<>();
            for (Future<Integer> future : futures) responses.add(future.get(15, TimeUnit.SECONDS));
            responses.sort(Integer::compareTo);
            assertEquals(List.of(201, 409), responses);
            assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE email = ?", Long.class, email));
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
            jdbc.update("DELETE FROM customers WHERE email = ?", email);
        }
    }

    private ObjectNode request() {
        return mapper.createObjectNode().put("fullName", "Khách hàng thử")
                .put("email", "test-" + UUID.randomUUID() + "@example.com");
    }

    private ResultActions create(JsonNode request) throws Exception {
        return mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(request)));
    }

    private ResultActions error(ResultActions result, int httpStatus, String code, String path) throws Exception {
        result.andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.status").value(httpStatus))
                .andExpect(jsonPath("$.error").value(code))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.path").value(path))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.details").isArray());
        assertEquals(6, mapper.readTree(result.andReturn().getResponse().getContentAsByteArray()).size());
        return result;
    }

    private void assertPage(MockHttpServletRequestBuilder request, int page, int size) throws Exception {
        List<Customer> sorted = customers.findAll().stream()
                .sorted(Comparator.comparing(Customer::getCreatedAt).reversed()).toList();
        long offset = (long) page * size;
        List<Customer> expected = offset >= sorted.size() ? List.of()
                : sorted.subList((int) offset, (int) Math.min(offset + size, sorted.size()));
        JsonNode result = mapper.readTree(mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals(5, result.size());
        assertEquals(page, result.get("page").asInt());
        assertEquals(size, result.get("size").asInt());
        assertEquals(sorted.size(), result.get("totalElements").asLong());
        assertEquals((sorted.size() + size - 1) / size, result.get("totalPages").asInt());
        assertEquals(expected.size(), result.get("content").size());
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i).getId().longValue(), result.get("content").get(i).get("id").asLong());
            assertEquals(6, result.get("content").get(i).size());
        }
    }
}
