package com.keyloop.operate.docviewer.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OpenApiDocumentationTest {

    private static final String SEARCH = "/api/v1/vehicles/{vin}/documents";

    @Autowired
    private MockMvc mvc;

    @Test
    void openApiDocumentDescribesTheSearchEndpoint() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.paths['" + SEARCH + "'].get").exists())
                .andExpect(jsonPath("$.paths['" + SEARCH + "'].get.responses.200").exists())
                .andExpect(jsonPath("$.paths['" + SEARCH + "'].get.responses.400").exists())
                .andExpect(jsonPath("$.paths['" + SEARCH + "'].get.responses.502").exists())
                .andExpect(jsonPath("$.paths['" + SEARCH + "'].get.responses.503").exists())
                .andExpect(jsonPath("$.paths['" + SEARCH + "'].get.responses.500").exists())
                .andExpect(jsonPath("$.paths['" + SEARCH + "'].get.parameters[0].name").value("vin"));
    }

    @Test
    void swaggerUiIsReachable() throws Exception {
        mvc.perform(get("/swagger-ui.html"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/swagger-ui/index.html"));

        mvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().doesNotExist("Content-Security-Policy"))
                .andExpect(header().doesNotExist("Strict-Transport-Security"));
    }
}
