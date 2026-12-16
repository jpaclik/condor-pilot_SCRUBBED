package com.jep.condors.ai;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

public class OpenAiResponseModels {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ResponsesRequest {
        private String model;
        private Boolean store;
        private InputTextFormat text;
        private List<Message> input;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InputTextFormat {
        private Format format;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Format {
        private String type;
        private String name;
        private JsonSchema jsonSchema;
        private Boolean strict;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class JsonSchema {
        private String type;
        private Map<String, Object> properties;
        private List<String> required;
        private Boolean additionalProperties;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Message {
        private String role;
        private List<Content> content;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Content {
        private String type;
        private String text;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ResponsesResponse {
        private List<Output> output;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Output {
        private List<Content> content;
    }
}