package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.application.RequestIds;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RequestCorrelationFilterTest {

    private final AtomicReference<String> seen = new AtomicReference<>();
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new Probe(seen))
            .addFilters(new RequestCorrelationFilter())
            .build();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void aMissingHeaderGetsAGeneratedIdAndTheThreadIsCleared() throws Exception {
        String returned = mvc.perform(get("/probe"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getHeader(RequestCorrelationFilter.HEADER);

        assertThat(returned).isNotBlank();
        assertThat(UUID.fromString(returned)).isNotNull();
        assertThat(seen).hasValue(returned);
        assertThat(MDC.get(RequestIds.MDC_KEY)).isNull();
    }

    @Test
    void aValidHeaderIsKeptAndReturned() throws Exception {
        mvc.perform(get("/probe").header(RequestCorrelationFilter.HEADER, "req_1-OK"))
                .andExpect(status().isOk())
                .andExpect(header().string(RequestCorrelationFilter.HEADER, "req_1-OK"));

        assertThat(seen).hasValue("req_1-OK");
        assertThat(MDC.get(RequestIds.MDC_KEY)).isNull();
    }

    @Test
    void anInvalidHeaderIsReplacedAndNeverEchoed() throws Exception {
        String injected = "bad\r\nX-Injected: yes";
        String returned = mvc.perform(get("/probe").header(RequestCorrelationFilter.HEADER, injected))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getHeader(RequestCorrelationFilter.HEADER);

        assertThat(returned).isNotEqualTo(injected);
        assertThat(returned).doesNotContain("\r", "\n", "Injected");
        assertThat(UUID.fromString(returned)).isNotNull();
        assertThat(seen).hasValue(returned);
        assertThat(MDC.get(RequestIds.MDC_KEY)).isNull();
    }

    @Test
    void aTooLongHeaderAndAHeaderWithSpacesAreReplaced() {
        assertThat(RequestCorrelationFilter.resolve(" ")).hasSize(36);
        assertThat(RequestCorrelationFilter.resolve("a".repeat(65))).hasSize(36);
        assertThat(RequestCorrelationFilter.resolve("has space")).hasSize(36);
        assertThat(RequestCorrelationFilter.resolve("  kept-token  ")).isEqualTo("kept-token");
    }

    @Test
    void mdcIsClearedWhenTheRequestFails() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/boom");
        request.addHeader(RequestCorrelationFilter.HEADER, "req-boom");
        MockHttpServletResponse response = new MockHttpServletResponse();

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        new RequestCorrelationFilter().doFilter(request, response, (req, res) -> {
                            throw new ServletException("boom");
                        }))
                .isInstanceOf(ServletException.class);

        assertThat(response.getHeader(RequestCorrelationFilter.HEADER)).isEqualTo("req-boom");
        assertThat(MDC.get(RequestIds.MDC_KEY)).isNull();
    }

    @RestController
    static class Probe {

        private final AtomicReference<String> seen;

        Probe(AtomicReference<String> seen) {
            this.seen = seen;
        }

        @GetMapping(value = "/probe", produces = MediaType.TEXT_PLAIN_VALUE)
        String probe() {
            seen.set(MDC.get(RequestIds.MDC_KEY));
            return "ok";
        }
    }
}
