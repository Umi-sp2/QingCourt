package campus;

import campus.exception.BusinessException;
import campus.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExceptionSliceTest {
    @RestController
    static class Errors {
        @GetMapping("/failure/{scenario}")
        public void fail(@PathVariable String scenario) {
            throw switch (scenario) {
                case "business" -> new BusinessException("请求已过期");
                case "duplicate" -> new DuplicateKeyException("private sql text");
                case "locked" -> new CannotAcquireLockException("private sql text");
                case "database" -> new DataAccessResourceFailureException("private sql text");
                case "login" -> new ResponseStatusException(HttpStatus.UNAUTHORIZED);
                case "throttle" -> new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
                default -> new NullPointerException("private stack detail");
            };
        }

        @PostMapping("/parse")
        public void parse(@RequestBody campus.dto.BookingRequest request) {}
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Errors())
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @ParameterizedTest
    @CsvSource({"business,400", "duplicate,409", "locked,409", "npe,500", "database,500", "login,401", "throttle,429"})
    void mapsStatusAndHidesInternalDetails(String scenario, int expected) throws Exception {
        var response = mvc.perform(get("/failure/" + scenario)).andExpect(status().is(expected))
                .andReturn().getResponse();
        String json = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(json.contains("private"));
        if (expected == 500) {
            assertTrue(json.contains("服务暂时不可用"));
        }
    }

    @Test
    void invalidDateInBodyIsBadRequest() throws Exception {
        mvc.perform(post("/parse").contentType("application/json").content("{\"day\":\"not-a-date\"}"))
                .andExpect(status().isBadRequest());
    }
}
