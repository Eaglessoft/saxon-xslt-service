/**
 * Compiles and executes XSLT transformations in memory using Saxon-HE.
 * It also applies security restrictions and output limits close to the transformation boundary.
 */
package com.eaglesoft.xslttransformationservice.engine;

import com.eaglesoft.xslttransformationservice.config.XsltTransformationProperties;
import com.eaglesoft.xslttransformationservice.exception.OutputSizeExceededException;
import com.eaglesoft.xslttransformationservice.exception.RequestValidationException;
import com.eaglesoft.xslttransformationservice.exception.XsltCompilationException;
import com.eaglesoft.xslttransformationservice.exception.XsltRuntimeException;
import java.io.IOException;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;
import net.sf.saxon.lib.Feature;
import net.sf.saxon.lib.ResourceRequest;
import net.sf.saxon.lib.ResourceResolver;
import net.sf.saxon.om.NameChecker;
import net.sf.saxon.s9api.DocumentBuilder;
import net.sf.saxon.s9api.ItemType;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltCompiler;
import net.sf.saxon.s9api.XsltExecutable;
import net.sf.saxon.trans.XPathException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

@Component
public class SaxonTransformationEngine {

  /**
   * What a transformation produced: the serialized text and the method it was serialized with.
   *
   * Nested here rather than sitting in the dto package because it is not part of the API
   * contract - it never reaches JSON. It travels from this class to the service, which folds
   * the method into TransformMetadata; that record is the shape clients actually see.
   */
  public record Output(String text, String method) {
  }

  private final Processor processor;
  private final long maxOutputSizeInBytes;
  private final ResourceResolver blockingResourceResolver = this::blockExternalResource;

  // Creates the Saxon processor and captures the configured output-size limit.
  public SaxonTransformationEngine(XsltTransformationProperties properties) {
    this.processor = new Processor(false);
    this.maxOutputSizeInBytes = properties.getMaxOutputSize().toBytes();
    configureSecurity();
  }

  // Compiles the stylesheet, runs the transformation, and returns the serialized result
  // together with the method it was serialized with.
  public Output transform(
      String input,
      String contentType,
      String xslt,
      Map<String, String> parameters
  ) {
    // Checked before compiling, so a bad name gets the same 400 even with invalid XSLT or input.
    validateParameterNames(parameters);
    XsltExecutable executable = compile(xslt);

    try {
      XdmNode sourceDocument = buildSourceDocument(input, contentType);
      Xslt30Transformer transformer = executable.load30();
      transformer.setStylesheetParameters(toStylesheetParameters(parameters));
      LimitedOutputWriter outputWriter = new LimitedOutputWriter(maxOutputSizeInBytes);
      // Created from the transformer so it carries the stylesheet's xsl:output, which is what makes METHOD readable.
      Serializer serializer = transformer.newSerializer(outputWriter);
      transformer.transform(sourceDocument.asSource(), serializer);
      String text = outputWriter.toString();
      return new Output(text, resolveOutputMethod(serializer, text));
    } catch (SaxonApiException exception) {
      OutputLimitExceededIOException outputLimitFailure = findCause(exception, OutputLimitExceededIOException.class);
      if (outputLimitFailure != null) {
        throw new OutputSizeExceededException(
            "Transformation output exceeds the maximum allowed size",
            "output size is " + outputLimitFailure.getActualSize() + " bytes but limit is "
                + outputLimitFailure.getMaxSize() + " bytes",
            exception
        );
      }

      throw new XsltRuntimeException(
          "XSLT execution failed",
          exception.getMessage(),
          exception
      );
    }
  }

  /**
   * The stylesheet's xsl:output method, as the serializer reports it after the run.
   *
   * A stylesheet without an explicit method leaves the property unset - and XSLT's own default
   * rule then picks HTML when the result root element is <html> - so an unreported method falls
   * back to reading the output itself. Guessing is the fallback, never the primary answer.
   */
  private String resolveOutputMethod(Serializer serializer, String text) {
    String reported = serializer.getOutputProperty(Serializer.Property.METHOD);
    if (reported != null && !reported.isBlank()) {
      return reported.trim().toLowerCase();
    }

    String head = text.length() > 512 ? text.substring(0, 512) : text;
    String lower = head.toLowerCase();
    if (lower.contains("<!doctype html") || lower.contains("<html")) {
      return "html";
    }
    return "xml";
  }

  // Applies processor-level settings that block external access and unsafe features.
  private void configureSecurity() {
    // Keep the processor locked down so request-provided stylesheets stay self-contained.
    processor.setConfigurationProperty(Feature.ALLOW_EXTERNAL_FUNCTIONS, false);
    processor.setConfigurationProperty(Feature.ALLOWED_PROTOCOLS, "");
    processor.setConfigurationProperty(Feature.DTD_VALIDATION, false);
    processor.setConfigurationProperty(Feature.XINCLUDE, false);
    processor.setConfigurationProperty(Feature.RESOURCE_RESOLVER, blockingResourceResolver);
  }

  // Compiles the supplied XSLT and converts Saxon failures into compilation exceptions.
  private XsltExecutable compile(String xslt) {
    try {
      XsltCompiler compiler = processor.newXsltCompiler();
      compiler.setResourceResolver(blockingResourceResolver);
      return compiler.compile(new StreamSource(new StringReader(xslt)));
    } catch (SaxonApiException exception) {
      throw new XsltCompilationException(
          "XSLT compilation failed",
          exception.getMessage(),
          exception
      );
    }
  }

  // Builds the Saxon source document from the input XML, or from the input JSON via json-to-xml.
  private XdmNode buildSourceDocument(String input, String contentType) throws SaxonApiException {
    if (MediaType.APPLICATION_JSON_VALUE.equals(contentType)) {
      // json-to-xml keeps duplicate keys unless asked to reject them.
      try {
        return (XdmNode) processor.newXPathCompiler()
            .evaluateSingle("json-to-xml(., map{'duplicates':'reject'})", new XdmAtomicValue(input));
      } catch (SaxonApiException exception) {
        throw new RequestValidationException(
            "INVALID_JSON_INPUT",
            "Invalid JSON input",
            exception.getMessage()
        );
      }
    }

    DocumentBuilder documentBuilder = processor.newDocumentBuilder();
    documentBuilder.setDTDValidation(false);
    return documentBuilder.build(new StreamSource(new StringReader(input)));
  }

  // Names are taken as unprefixed, no-namespace names. QName throws on a colon and silently
  // accepts names such as "" that never match.
  private void validateParameterNames(Map<String, String> parameters) {
    if (parameters == null) {
      return;
    }

    for (String name : parameters.keySet()) {
      if (!NameChecker.isValidNCName(name)) {
        throw new RequestValidationException(
            "VALIDATION_ERROR",
            "Request validation failed",
            "parameters: '" + name + "' is not a valid parameter name"
        );
      }
    }
  }

  // Values go in as xs:untypedAtomic so a typed xsl:param (e.g. as="xs:integer") casts them.
  private Map<QName, XdmAtomicValue> toStylesheetParameters(Map<String, String> parameters)
      throws SaxonApiException {
    Map<QName, XdmAtomicValue> stylesheetParameters = new HashMap<>();
    if (parameters == null) {
      return stylesheetParameters;
    }

    for (Map.Entry<String, String> parameter : parameters.entrySet()) {
      stylesheetParameters.put(
          new QName(parameter.getKey()),
          new XdmAtomicValue(parameter.getValue(), ItemType.UNTYPED_ATOMIC)
      );
    }
    return stylesheetParameters;
  }

  // Rejects any attempt to resolve external resources from user-provided stylesheets.
  private Source blockExternalResource(ResourceRequest request) throws XPathException {
    throw new XPathException("External resource access is disabled");
  }

  // Walks the exception chain to locate a nested failure of the requested type.
  private <T extends Throwable> T findCause(Throwable throwable, Class<T> expectedType) {
    Throwable current = throwable;
    while (current != null) {
      if (expectedType.isInstance(current)) {
        return expectedType.cast(current);
      }
      current = current.getCause();
    }
    return null;
  }

  private static final class LimitedOutputWriter extends Writer {

    private final long maxSize;
    private final StringBuilder buffer = new StringBuilder();
    private long currentSize;

    // Initializes the in-memory writer with the configured maximum byte size.
    private LimitedOutputWriter(long maxSize) {
      this.maxSize = maxSize;
    }

    // Converts character-buffer writes into string writes so size checks stay centralized.
    @Override
    public void write(char[] cbuf, int off, int len) throws IOException {
      write(new String(cbuf, off, len));
    }

    // Appends output only while the accumulated UTF-8 size remains within the limit.
    @Override
    public void write(String str) throws IOException {
      long nextSize = currentSize + str.getBytes(StandardCharsets.UTF_8).length;
      if (nextSize > maxSize) {
        throw new OutputLimitExceededIOException(nextSize, maxSize);
      }

      buffer.append(str);
      currentSize = nextSize;
    }

    // Leaves flush as a no-op because all output is buffered in memory.
    @Override
    public void flush() {
      // No-op because output is buffered in memory.
    }

    // Leaves close as a no-op because the writer does not hold external resources.
    @Override
    public void close() {
      // No-op because there is no external resource to close.
    }

    // Returns the buffered transformation output as a string.
    @Override
    public String toString() {
      return buffer.toString();
    }
  }

  private static final class OutputLimitExceededIOException extends IOException {

    private final long actualSize;
    private final long maxSize;

    // Captures the actual and allowed output sizes when the writer exceeds its limit.
    private OutputLimitExceededIOException(long actualSize, long maxSize) {
      super("Transformation output exceeds the configured limit");
      this.actualSize = actualSize;
      this.maxSize = maxSize;
    }

    // Returns the byte size that triggered the output limit failure.
    private long getActualSize() {
      return actualSize;
    }

    // Returns the maximum byte size allowed for the transformation output.
    private long getMaxSize() {
      return maxSize;
    }
  }
}

