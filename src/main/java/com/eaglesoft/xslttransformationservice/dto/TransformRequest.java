/**
 * Represents the incoming transform request body with raw XSLT and XML or JSON input.
 * Bean validation on this record enforces the required fields before processing starts.
 */
package com.eaglesoft.xslttransformationservice.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;

public record TransformRequest(
    @NotBlank(message = "xslt must be provided") String xslt,
    @JsonAlias("xml") @NotBlank(message = "input must be provided") String input,
    String contentType
) {
}

