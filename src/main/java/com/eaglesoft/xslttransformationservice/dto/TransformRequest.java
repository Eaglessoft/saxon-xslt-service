/**
 * Represents the incoming transform request body with raw XSLT, XML or JSON input and optional
 * stylesheet parameters. Bean validation on this record enforces the required fields before
 * processing starts.
 */
package com.eaglesoft.xslttransformationservice.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

public record TransformRequest(
    @NotBlank(message = "xslt must be provided") String xslt,
    @JsonAlias("xml") @NotBlank(message = "input must be provided") String input,
    String contentType,
    Map<String, @NotNull(message = "parameter value must be provided") String> parameters
) {
}

