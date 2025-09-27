package com.example.meta;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.io.CharacterEscapes;
import com.fasterxml.jackson.core.io.SerializedString;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PageMetaExtractor {

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: java -jar page-meta-extractor-1.0.0.jar <url>");
            System.exit(1);
        }
        String url = args[0];
        Document doc;
        try {
            doc = Jsoup.connect(url)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/139.0.0.0 Safari/537.36")
                    .timeout((int) Duration.ofSeconds(15).toMillis())
                    .followRedirects(true)
                    .get();
            doc.outputSettings().charset("UTF-8");
        } catch (SocketTimeoutException e) {
            emitJson(url, null, null, null, null, null, "timeout");
            return;
        } catch (Exception e) {
            emitJson(url, null, null, null, null, null, e.getClass().getSimpleName().toLowerCase());
            return;
        }

        String resolved = doc.location();

        String title = firstNonBlank(
                metaProp(doc, "og:title"),
                metaName(doc, "twitter:title"),
                textOrNull(doc.selectFirst("title")),
                textOrNull(doc.selectFirst("h1")),
                metaName(doc, "title")
        );

        String author = firstNonBlank(
                metaName(doc, "author"),
                metaProp(doc, "article:author"),
                metaName(doc, "byline"),
                authorFromBylineHeuristic(doc)
        );

        String description = firstNonBlank(
                metaProp(doc, "og:description"),
                metaName(doc, "twitter:description"),
                metaName(doc, "description")
        );

        if (description == null) {
            Element p = doc.select("div.mw-parser-output > p").stream()
                    .filter(e -> !e.text().isBlank())
                    .findFirst()
                    .orElse(null);
            if (p != null) description = p.text().trim();
        }

        // Handle type metadata
        String type = firstNonBlank(
                metaProp(doc, "og:type"),
                metaName(doc, "type")
        );

        // Check Schema.org JSON-LD for @type
        Elements scripts = doc.select("script[type=application/ld+json]");
        ObjectMapper om = new ObjectMapper();
        for (Element script : scripts) {
            String json = script.html();
            try {
                JsonNode node = om.readTree(json);
                if (node.has("@type")) {
                    type = node.get("@type").asText();
                    break;
                } else if (node.isArray() && node.get(0).has("@type")) {
                    type = node.get(0).get("@type").asText();
                    break;
                }
            } catch (Exception ignored) {
            }
        }

        emitJson(url, resolved, safe(title), safe(author), safe(description), type, null);
    }

    private static String metaProp(Document doc, String property) {
        Element e = doc.selectFirst("meta[property=" + property + "]");
        return contentOrNull(e);
    }

    private static String metaName(Document doc, String name) {
        Element e = doc.selectFirst("meta[name=" + name + "]");
        return contentOrNull(e);
    }

    private static String contentOrNull(Element e) {
        if (e == null) return null;
        String v = e.attr("content");
        return v == null || v.trim().isEmpty() ? null : v.trim();
    }

    private static String textOrNull(Element e) {
        if (e == null) return null;
        String v = e.text();
        return v == null || v.trim().isEmpty() ? null : v.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (!isBlank(v)) return v.trim();
        }
        return null;
    }

    private static String safe(String s) {
        return isBlank(s) ? null : s;
    }

    private static final Pattern BYLINE = Pattern.compile("\\b[Bb]y\\s+([A-Z][A-Za-z.'\\-]+(?:\\s+[A-Z][A-Za-z.'\\-]+){0,3})\\b");

    private static String authorFromBylineHeuristic(Document doc) {
        List<String> selectorCandidates = List.of(
                "[class*=byline]",
                "[class*=author]",
                "header, .article-header, .post-header, .entry-header",
                "meta[itemprop=author]"
        );
        for (String sel : selectorCandidates) {
            Element e = doc.selectFirst(sel);
            if (e != null) {
                String t = e.text();
                if (!isBlank(t)) {
                    Matcher m = BYLINE.matcher(t);
                    if (m.find()) return m.group(1);
                }
            }
        }
        String body = doc.text();
        body = body.length() > 1000 ? body.substring(0, 1000) : body;
        Matcher m = BYLINE.matcher(body);
        return m.find() ? m.group(1) : null;
    }

    private static void emitJson(String input, String resolved, String title,
                                 String author, String description, String type, String error) throws Exception {
        ObjectMapper om = new ObjectMapper();

        // Ensure all non-ASCII characters are properly escaped
        om.getFactory().setCharacterEscapes(new CharacterEscapes() {
            private final int[] asciiEscapes = CharacterEscapes.standardAsciiEscapesForJSON();
            @Override
            public int[] getEscapeCodesForAscii() { return asciiEscapes; }
            @Override
            public SerializedString getEscapeSequence(int ch) { return null; }
        });

        ObjectNode root = om.createObjectNode();
        root.put("inputUrl", input);
        if (resolved != null) root.put("resolvedUrl", resolved);
        if (title != null) root.put("title", title);
        if (author != null) root.put("author", author);
        if (description != null) root.put("description", description);
        if (type != null) root.put("type", type);
        if (error != null) root.put("error", error);

        System.out.println(om.writerWithDefaultPrettyPrinter()
                             .with(JsonGenerator.Feature.ESCAPE_NON_ASCII)
                             .writeValueAsString(root));
    }
}
