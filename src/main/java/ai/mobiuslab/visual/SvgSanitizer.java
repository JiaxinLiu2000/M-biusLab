package ai.mobiuslab.visual;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure, stateless allowlist sanitizer for untrusted (agent-drawn) SVG; thread-safe. */
@org.springframework.stereotype.Component
public final class SvgSanitizer {

    /** Maximum accepted input size in UTF-8 bytes. */
    public static final int MAX_BYTES = 20 * 1024;

    static final String SVG_NS = "http://www.w3.org/2000/svg";
    static final String XLINK_NS = "http://www.w3.org/1999/xlink";

    private static final Set<String> ELEMENTS = Set.of("svg", "g", "path", "circle", "ellipse", "line", "polyline",
            "polygon", "rect", "defs", "linearGradient", "radialGradient", "stop", "clipPath", "mask", "title", "desc",
            "style", "animate", "animateTransform", "animateMotion", "set");

    private static final Set<String> TEXT_ELEMENTS = Set.of("title", "desc", "style");

    private static final Set<String> ATTRIBUTES = Set.of("id", "class", "style", "viewBox", "version", "width",
            "height", "x", "y", "x1", "y1", "x2", "y2", "cx", "cy", "r", "rx", "ry", "d", "points", "pathLength",
            "fill", "fill-opacity", "fill-rule", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin",
            "stroke-dasharray", "stroke-dashoffset", "stroke-opacity", "stroke-miterlimit", "opacity", "transform",
            "transform-origin", "transform-box", "vector-effect", "clip-path", "clip-rule", "mask", "offset",
            "stop-color", "stop-opacity", "gradientUnits", "gradientTransform", "spreadMethod", "fx", "fy", "fr",
            "clipPathUnits", "maskUnits", "maskContentUnits", "preserveAspectRatio", "attributeName",
            "attributeType", "from", "to", "by", "values", "keyTimes", "keySplines", "keyPoints", "calcMode", "dur",
            "begin", "end", "repeatCount", "repeatDur", "additive", "accumulate", "type", "path", "rotate",
            "restart", "min", "max", "display", "visibility", "role", "aria-label", "aria-hidden", "focusable",
            "shape-rendering", "paint-order", "color", "href");

    /** Attributes that may only reference a local fragment ({@code #id}). */
    private static final Set<String> LOCAL_REF_ATTRIBUTES = Set.of("href");

    private static final Pattern URL_CALL = Pattern.compile("url\\s*\\(\\s*(['\"]?)([^)'\"]*)\\1\\s*\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LOCAL_REF = Pattern.compile("#[A-Za-z_][\\w.-]*");
    private static final List<String> FORBIDDEN_TOKENS = List.of("javascript:", "vbscript:", "data:", "http:",
            "https:", "file:", "ftp:", "@import", "expression(", "behavior:", "-moz-binding", "<!--", "<script",
            "</style");

    /** Thrown when an SVG is rejected; carries every reason found. */
    public static final class SvgRejectedException extends ai.mobiuslab.common.MobiusException {

        private final List<String> reasons;

        /** Creates the exception from a non-empty list of reasons. */
        public SvgRejectedException(List<String> reasons) {
            super(ai.mobiuslab.common.ErrorCode.VALIDATION, "unsafe or invalid SVG: " + String.join("; ", reasons));
            this.reasons = List.copyOf(reasons);
        }

        /** Human-readable rejection reasons (fed back to the drawing agent). */
        public List<String> reasons() {
            return reasons;
        }
    }

    /** Validates {@code svg} and returns a normalized copy; throws {@link SvgRejectedException} with reasons. */
    public String sanitize(String svg) {
        if (svg == null || svg.isBlank()) {
            throw new SvgRejectedException(List.of("empty SVG"));
        }
        if (svg.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new SvgRejectedException(List.of("SVG larger than " + MAX_BYTES + " bytes"));
        }
        Document doc = parse(svg.strip());
        Element root = doc.getDocumentElement();
        List<String> reasons = new ArrayList<>();
        if (!"svg".equals(localName(root)) || !SVG_NS.equals(root.getNamespaceURI())) {
            reasons.add("root element must be <svg xmlns=\"" + SVG_NS + "\">");
        }
        if (!root.hasAttribute("viewBox")) {
            reasons.add("root <svg> needs a viewBox");
        }
        StringBuilder out = new StringBuilder(svg.length());
        write(root, out, reasons, true);
        if (!reasons.isEmpty()) {
            throw new SvgRejectedException(reasons);
        }
        return out.toString();
    }

    private static Document parse(String svg) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(new DefaultHandler());
            b.setEntityResolver((publicId, systemId) -> {
                throw new SAXException("external entities are not allowed");
            });
            return b.parse(new InputSource(new StringReader(svg)));
        } catch (SAXException e) {
            throw new SvgRejectedException(List.of("not well-formed or forbidden XML (DOCTYPE/entities): "
                    + e.getMessage()));
        } catch (ParserConfigurationException | IOException e) {
            throw new SvgRejectedException(List.of("cannot parse SVG: " + e.getMessage()));
        }
    }

    private void write(Element el, StringBuilder out, List<String> reasons, boolean root) {
        String name = localName(el);
        String ns = el.getNamespaceURI();
        if (!ELEMENTS.contains(name) || (ns != null && !SVG_NS.equals(ns))) {
            reasons.add("element <" + el.getTagName() + "> is not allowed");
            return;
        }
        out.append('<').append(name);
        if (root) {
            out.append(" xmlns=\"").append(SVG_NS).append('"');
        }
        NamedNodeMap attrs = el.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Attr a = (Attr) attrs.item(i);
            String attrName = a.getName();
            if (attrName.equals("xmlns") || attrName.startsWith("xmlns:")) {
                String v = a.getValue();
                if (!SVG_NS.equals(v) && !XLINK_NS.equals(v)) {
                    reasons.add("namespace " + v + " is not allowed");
                }
                continue;
            }
            String local = localName(a);
            String attrNs = a.getNamespaceURI();
            boolean xlinkHref = XLINK_NS.equals(attrNs) && "href".equals(local);
            if (local.toLowerCase(Locale.ROOT).startsWith("on")) {
                reasons.add("event attribute " + attrName + " is not allowed");
                continue;
            }
            if (!xlinkHref && (attrNs != null || !ATTRIBUTES.contains(local))) {
                reasons.add("attribute " + attrName + " on <" + name + "> is not allowed");
                continue;
            }
            String value = a.getValue();
            if (xlinkHref || LOCAL_REF_ATTRIBUTES.contains(local)) {
                if (!LOCAL_REF.matcher(value.strip()).matches()) {
                    reasons.add(attrName + " must be a local #id reference");
                    continue;
                }
            }
            if ("attributeName".equals(local)) {
                String target = value.strip().toLowerCase(Locale.ROOT);
                if (target.startsWith("on") || target.contains("href") || target.equals("style")) {
                    reasons.add("animating " + value + " is not allowed");
                    continue;
                }
            }
            checkValue(value, attrName, reasons);
            out.append(' ').append(xlinkHref ? "href" : local).append("=\"").append(escape(value, true)).append('"');
        }
        StringBuilder body = new StringBuilder();
        NodeList children = el.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node c = children.item(i);
            switch (c.getNodeType()) {
                case Node.ELEMENT_NODE -> write((Element) c, body, reasons, false);
                case Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    String text = c.getNodeValue();
                    if (TEXT_ELEMENTS.contains(name)) {
                        checkValue(text, "<" + name + "> text", reasons);
                        body.append(escape(text, false));
                    } else if (!text.isBlank()) {
                        reasons.add("text content inside <" + name + "> is not allowed");
                    } else {
                        body.append('\n');
                    }
                }
                case Node.COMMENT_NODE -> {
                    // comments are dropped during normalization
                }
                case Node.PROCESSING_INSTRUCTION_NODE -> reasons.add("processing instructions are not allowed");
                case Node.ENTITY_REFERENCE_NODE -> reasons.add("entity references are not allowed");
                default -> reasons.add("unsupported XML node type " + c.getNodeType());
            }
        }
        String inner = body.toString().replaceAll("\\n{2,}", "\n");
        if (inner.isBlank()) {
            out.append("/>");
        } else {
            out.append('>').append(inner).append("</").append(name).append('>');
        }
    }

    private static void checkValue(String value, String where, List<String> reasons) {
        String compact = value.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        for (String token : FORBIDDEN_TOKENS) {
            if (compact.contains(token)) {
                reasons.add(where + " contains forbidden '" + token + "'");
            }
        }
        if (compact.contains("\\")) {
            reasons.add(where + " contains CSS/escape backslashes");
        }
        Matcher m = URL_CALL.matcher(value);
        while (m.find()) {
            if (!LOCAL_REF.matcher(m.group(2).strip()).matches()) {
                reasons.add(where + " references a non-local url(" + m.group(2) + ")");
            }
        }
        if (compact.contains("url(") && !URL_CALL.matcher(value).find()) {
            reasons.add(where + " contains a malformed url(");
        }
    }

    private static String localName(Node n) {
        return n.getLocalName() != null ? n.getLocalName() : n.getNodeName();
    }

    private static String escape(String s, boolean attribute) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append(attribute ? "&gt;" : ">");
                case '"' -> b.append(attribute ? "&quot;" : "\"");
                default -> b.append(c);
            }
        }
        return b.toString();
    }
}
