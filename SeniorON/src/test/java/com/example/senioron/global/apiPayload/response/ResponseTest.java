package com.example.senioron.global.apiPayload.response;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.senioron.global.apiPayload.code.ResultCode;
import org.junit.jupiter.api.Test;

class ResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void noDataSuccessResponseIncludesExplicitNullDataAndCustomMessage() throws Exception {
        var response = Response.okNoData("무활동 감지가 비활성화되어 이벤트를 생성하지 않았습니다.");

        var json = objectMapper.readTree(objectMapper.writeValueAsString(response));

        assertThat(json.path("status").asText()).isEqualTo("OK");
        assertThat(json.path("code").asText()).isEqualTo(ResultCode.OK.getCode());
        assertThat(json.path("message").asText())
                .isEqualTo("무활동 감지가 비활성화되어 이벤트를 생성하지 않았습니다.");
        assertThat(json.has("data")).isTrue();
        assertThat(json.get("data").isNull()).isTrue();
    }

    @Test
    void ordinaryNullDataResponseKeepsExistingOmissionBehavior() throws Exception {
        var json = objectMapper.readTree(objectMapper.writeValueAsString(Response.ok()));

        assertThat(json.has("data")).isFalse();
    }
}
