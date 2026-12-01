package com.keyloop.operate.docviewer.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class ApiSecurityHeadersFilterTest {

    @Test
    void responsesCarryApiHeadersAndDoNotEnableCorsOrHsts() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/vehicles/1HGCM82633A004352/documents");
        MockHttpServletResponse response = new MockHttpServletResponse();

        new ApiSecurityHeadersFilter().doFilter(request, response, (req, res) -> res.getWriter().write("{\"vin\":\"1HGCM82633A004352\"}"));

        assertThat(response.getHeader(ApiSecurityHeadersFilter.CONTENT_TYPE_OPTIONS)).isEqualTo("nosniff");
        assertThat(response.getHeader(ApiSecurityHeadersFilter.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(response.getHeader(ApiSecurityHeadersFilter.FRAME_OPTIONS)).isEqualTo("DENY");
        assertThat(response.getHeader(ApiSecurityHeadersFilter.REFERRER_POLICY)).isEqualTo("no-referrer");
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(response.getHeader("Strict-Transport-Security")).isNull();
        assertThat(response.getHeader("Content-Security-Policy")).isNull();
        assertThat(response.getContentAsString()).contains("1HGCM82633A004352");
    }
}
