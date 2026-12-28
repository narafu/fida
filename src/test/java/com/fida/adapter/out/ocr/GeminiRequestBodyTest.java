package com.fida.adapter.out.ocr;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GeminiRequestBody 테스트")
class GeminiRequestBodyTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    @DisplayName("운영 요청은 프롬프트·PNG 이미지·temperature 0·JSON 응답만 담고 스키마는 없다")
    void production_body_has_prompt_image_and_fixed_config() {
        var body = GeminiRequestBody.of("프롬프트", List.of(new byte[]{1, 2, 3}), null);

        var expected = MAPPER.readTree("""
                {"contents":[{"parts":[{"text":"프롬프트"},
                  {"inline_data":{"mime_type":"image/png","data":"AQID"}}]}],
                 "generationConfig":{"temperature":0,"responseMimeType":"application/json"}}""");
        JsonNode actual = MAPPER.valueToTree(body);
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    @DisplayName("재생 도구가 스키마를 주면 generationConfig에 responseJsonSchema로 넣는다")
    void schema_is_added_only_when_given() {
        var body = GeminiRequestBody.of("p", List.of(new byte[]{1}, new byte[]{2}), Map.of("type", "object"));

        JsonNode tree = MAPPER.valueToTree(body);
        assertThat(tree.at("/generationConfig/responseJsonSchema/type").asString()).isEqualTo("object");
        assertThat(tree.at("/contents/0/parts").size()).isEqualTo(3);
    }
}
