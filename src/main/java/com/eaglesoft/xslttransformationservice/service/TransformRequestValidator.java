/**
 * Enforces request size limits before the transformation engine is invoked.
 * This keeps operational guardrails out of controllers and close to the service workflow.
 */
package com.eaglesoft.xslttransformationservice.service;

import com.eaglesoft.xslttransformationservice.config.XsltTransformationProperties;
import com.eaglesoft.xslttransformationservice.dto.TransformRequest;
import com.eaglesoft.xslttransformationservice.exception.RequestValidationException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

@Component
public class TransformRequestValidator {

  private final XsltTransformationProperties properties;

  public TransformRequestValidator(XsltTransformationProperties properties) {
    this.properties = properties;
  }

  public void validate(TransformRequest request) {
    // Centralize size checks so every transformation path uses the same limits.
    if (MediaType.APPLICATION_JSON_VALUE.equals(request.contentType())) {
      validateMaxSize("json", request.input(), properties.getMaxJsonSize().toBytes());
    } else {
      validateMaxSize("xml", request.input(), properties.getMaxXmlSize().toBytes());
    }
    validateMaxSize("xslt", request.xslt(), properties.getMaxXsltSize().toBytes());
    validateMaxSize(
        "parameters",
        sizeOf(request.parameters()),
        properties.getMaxParametersSize().toBytes()
    );
  }

  private void validateMaxSize(String fieldName, String value, long maxSizeInBytes) {
    if (value == null) {
      return;
    }

    validateMaxSize(fieldName, value.getBytes(StandardCharsets.UTF_8).length, maxSizeInBytes);
  }

  private void validateMaxSize(String fieldName, long actualSize, long maxSizeInBytes) {
    if (actualSize > maxSizeInBytes) {
      throw new RequestValidationException(
          "INPUT_SIZE_EXCEEDED",
          fieldName + " exceeds the maximum allowed size",
          fieldName + " size is " + actualSize + " bytes but limit is " + maxSizeInBytes + " bytes"
      );
    }
  }

  // Names count too, so this one limit also bounds how many parameters are sent.
  private long sizeOf(Map<String, String> parameters) {
    if (parameters == null) {
      return 0;
    }

    long size = 0;
    for (Map.Entry<String, String> parameter : parameters.entrySet()) {
      size += parameter.getKey().getBytes(StandardCharsets.UTF_8).length;
      size += parameter.getValue().getBytes(StandardCharsets.UTF_8).length;
    }
    return size;
  }
}

