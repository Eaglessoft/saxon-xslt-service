/**
 * Represents the incoming transform request body with raw XSLT and either XML or JSON content.
 * Bean validation on this record enforces the required xslt field before processing starts.
 */
package com.eaglesoft.xslttransformationservice.dto;

import jakarta.validation.constraints.NotBlank;

public record TransformRequest(
    @NotBlank(message = "xslt must be provided") String xslt,
    String xml,
    String json
) {
}

