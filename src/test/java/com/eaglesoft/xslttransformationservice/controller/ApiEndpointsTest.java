/**
 * Exercises the main HTTP endpoints for healthy, successful, and failing request paths.
 * These tests protect the public API contract from accidental regressions.
 */
package com.eaglesoft.xslttransformationservice.controller;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class ApiEndpointsTest {

  @Autowired
  private MockMvc mockMvc;

  // Verifies that the health endpoint reports the service as available.
  @Test
  void healthReturnsUp() throws Exception {
    mockMvc.perform(get("/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }

  // Verifies that embeddable clients can complete the browser CORS preflight for /transform.
  @Test
  void transformSupportsCorsPreflight() throws Exception {
    mockMvc.perform(options("/transform")
            .header("Origin", "https://example.com")
            .header("Access-Control-Request-Method", "POST"))
        .andExpect(status().isOk())
        .andExpect(header().string("Access-Control-Allow-Origin", "*"))
        .andExpect(header().string("Access-Control-Allow-Methods", containsString("POST")));
  }

  // Verifies that a valid transform request returns result data with metadata.
  @Test
  void transformReturnsResult() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"/root/item\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root><item>Hello</item></root>\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("<?xml version=\"1.0\" encoding=\"UTF-8\"?><result>Hello</result>"))
        .andExpect(jsonPath("$.metadata.executionTimeMs").isNumber())
        .andExpect(jsonPath("$.metadata.inputSize").isNumber())
        .andExpect(jsonPath("$.metadata.outputSize").value(60));
  }

  // Verifies that malformed XML is surfaced through the standard runtime error envelope.
  @Test
  void transformRejectsMalformedXml() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"/root/item\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root><item>Hello</root>\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.error.code").value("XSLT_RUNTIME_ERROR"))
        .andExpect(jsonPath("$.error.message").value("XSLT execution failed"))
        .andExpect(jsonPath("$.error.details", containsString("XML parser")));
  }

  // Verifies that invalid XSLT is rejected with the compilation error contract.
  @Test
  void transformRejectsInvalidXslt() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\"><xsl:template match=\\\"/\\\"><result>Hello</result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root><item>Hello</item></root>\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("XSLT_COMPILATION_ERROR"))
        .andExpect(jsonPath("$.error.message").value("XSLT compilation failed"))
        .andExpect(jsonPath("$.error.details").isNotEmpty());
  }

  // Verifies that stylesheets cannot pull in external resources through the public API.
  @Test
  void transformRejectsExternalResources() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:include href=\\\"https://example.com/external.xsl\\\"/></xsl:stylesheet>\",
          \"xml\": \"<root><item>Hello</item></root>\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("XSLT_COMPILATION_ERROR"))
        .andExpect(jsonPath("$.error.message").value("XSLT compilation failed"))
        .andExpect(jsonPath("$.error.details", containsString("External resource access is disabled")));
  }

  // Verifies that runtime failures are returned through the standard API error envelope.
  @Test
  void transformReportsRuntimeFailure() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:template match=\\\"/\\\"><xsl:message terminate=\\\"yes\\\">Forced runtime failure</xsl:message></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root><item>Hello</item></root>\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.error.code").value("XSLT_RUNTIME_ERROR"))
        .andExpect(jsonPath("$.error.message").value("XSLT execution failed"))
        .andExpect(jsonPath("$.error.details").isNotEmpty());
  }

  // Verifies that requests missing XML are rejected by API validation.
  @Test
  void transformRejectsMissingXml() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\"/>\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.error.message").value("Request validation failed"))
        .andExpect(jsonPath("$.error.details").value("input: input must be provided"));
  }

  // Verifies that blank XSLT input is rejected before transformation begins.
  @Test
  void transformRejectsBlankXslt() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"   \",
          \"xml\": \"<root/>\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.error.message").value("Request validation failed"))
        .andExpect(jsonPath("$.error.details").value("xslt: xslt must be provided"));
  }

  // Verifies that JSON input is transformed through its json-to-xml document with numbers kept as written.
  @Test
  void transformAcceptsJson() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\" xmlns:fn=\\\"http://www.w3.org/2005/xpath-functions\\\" exclude-result-prefixes=\\\"fn\\\"><xsl:template match=\\\"/fn:map\\\"><amount><xsl:value-of select=\\\"fn:number[@key='amount']\\\"/></amount></xsl:template></xsl:stylesheet>\",
          \"input\": \"{\\\"amount\\\": 1225.00}\",
          \"contentType\": \"application/json\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("<?xml version=\"1.0\" encoding=\"UTF-8\"?><amount>1225.00</amount>"));
  }

  // Verifies that JSON input with duplicate keys is rejected as invalid JSON input.
  @Test
  void transformRejectsInvalidJson() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"/>\",
          \"input\": \"{\\\"a\\\": 1, \\\"a\\\": 2}\",
          \"contentType\": \"application/json\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_JSON_INPUT"))
        .andExpect(jsonPath("$.error.message").value("Invalid JSON input"));
  }

  // Verifies that malformed JSON still returns the standardized error response.
  @Test
  void transformRejectsMalformedJson() throws Exception {
    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{invalid-json}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("MALFORMED_REQUEST"))
        .andExpect(jsonPath("$.error.message").value("Request body is invalid JSON"));
  }

  // Verifies that a supplied parameter replaces the stylesheet's default value.
  @Test
  void transformAppliesParameters() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:param name=\\\"greeting\\\" select=\\\"'Hello'\\\"/><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"$greeting\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root/>\",
          \"parameters\": {\"greeting\": \"Hi\"}
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result")
            .value("<?xml version=\"1.0\" encoding=\"UTF-8\"?><result>Hi</result>"));
  }

  // Verifies that a parameter the stylesheet does not declare is ignored and the default is kept.
  @Test
  void transformIgnoresUndeclaredParameters() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:param name=\\\"greeting\\\" select=\\\"'Hello'\\\"/><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"$greeting\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root/>\",
          \"parameters\": {\"other\": \"Hi\"}
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result")
            .value("<?xml version=\"1.0\" encoding=\"UTF-8\"?><result>Hello</result>"));
  }

  // Verifies that a parameter value is cast to the type its xsl:param declares.
  @Test
  void transformCastsParameterToDeclaredType() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\" xmlns:xs=\\\"http://www.w3.org/2001/XMLSchema\\\" exclude-result-prefixes=\\\"xs\\\"><xsl:param name=\\\"count\\\" as=\\\"xs:integer\\\" select=\\\"0\\\"/><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"$count + 1\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root/>\",
          \"parameters\": {\"count\": \"41\"}
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result")
            .value("<?xml version=\"1.0\" encoding=\"UTF-8\"?><result>42</result>"));
  }

  // Verifies that a missing required parameter fails the transformation.
  @Test
  void transformRejectsMissingRequiredParameter() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\" xmlns:xs=\\\"http://www.w3.org/2001/XMLSchema\\\" exclude-result-prefixes=\\\"xs\\\"><xsl:param name=\\\"id\\\" as=\\\"xs:string\\\" required=\\\"yes\\\"/><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"$id\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root/>\"
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.error.code").value("XSLT_RUNTIME_ERROR"))
        .andExpect(jsonPath("$.error.message").value("XSLT execution failed"))
        .andExpect(jsonPath("$.error.details",
            containsString("No value supplied for required parameter id")));
  }

  // Verifies that a parameter name that cannot name an xsl:param is rejected.
  @Test
  void transformRejectsInvalidParameterName() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:param name=\\\"greeting\\\" select=\\\"'Hello'\\\"/><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"$greeting\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root/>\",
          \"parameters\": {\"a:b\": \"Hi\"}
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.error.message").value("Request validation failed"))
        .andExpect(jsonPath("$.error.details")
            .value("parameters: 'a:b' is not a valid parameter name"));
  }

  // Verifies that an empty parameter name is rejected like any other invalid name.
  @Test
  void transformRejectsEmptyParameterName() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:param name=\\\"greeting\\\" select=\\\"'Hello'\\\"/><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"$greeting\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root/>\",
          \"parameters\": {\"\": \"Hi\"}
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.error.message").value("Request validation failed"))
        .andExpect(jsonPath("$.error.details")
            .value("parameters: '' is not a valid parameter name"));
  }

  // Verifies that a null parameter value is rejected by API validation.
  @Test
  void transformRejectsNullParameterValue() throws Exception {
    String requestBody = """
        {
          \"xslt\": \"<xsl:stylesheet version=\\\"3.0\\\" xmlns:xsl=\\\"http://www.w3.org/1999/XSL/Transform\\\"><xsl:param name=\\\"greeting\\\" select=\\\"'Hello'\\\"/><xsl:template match=\\\"/\\\"><result><xsl:value-of select=\\\"$greeting\\\"/></result></xsl:template></xsl:stylesheet>\",
          \"xml\": \"<root/>\",
          \"parameters\": {\"greeting\": null}
        }
        """;

    mockMvc.perform(post("/transform")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.error.message").value("Request validation failed"))
        .andExpect(jsonPath("$.error.details")
            .value("parameters[greeting]: parameter value must be provided"));
  }
}
