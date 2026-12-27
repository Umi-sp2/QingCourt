package campus.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ChatRequest(@JsonProperty("q") String question) {
}
