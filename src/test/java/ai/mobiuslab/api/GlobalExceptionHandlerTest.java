package ai.mobiuslab.api;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies ErrorCode → HTTP mapping and the error body shape. */
class GlobalExceptionHandlerTest {

    @RestController
    static class Thrower {
        @GetMapping("/throw/{code}")
        String fail(@PathVariable String code) {
            if ("BOOM".equals(code)) {
                throw new IllegalStateException("boom");
            }
            throw new MobiusException(ErrorCode.valueOf(code), "test " + code);
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Thrower())
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void safetyDeniedIs403() throws Exception {
        mvc.perform(get("/throw/SAFETY_DENIED")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SAFETY_DENIED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void notFoundIs404() throws Exception {
        mvc.perform(get("/throw/NOT_FOUND")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("NOT_FOUND: test NOT_FOUND"));
    }

    @Test
    void unknownIs500() throws Exception {
        mvc.perform(get("/throw/BOOM")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL"));
    }
}
