package com.firebreak.catalog.internal.imports;

import com.firebreak.catalog.api.AlertMatchSpec;
import com.firebreak.catalog.api.OnCallSpec;
import com.firebreak.catalog.api.RunbookSpec;
import com.firebreak.catalog.api.ServiceSpec;
import com.firebreak.catalog.internal.imports.ImportParseException.Kind;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.inspector.UnTrustedTagInspector;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads an import file (YAML or JSON, same shape, specs 7.1) into {@link ServiceSpec}s without ever instantiating
 * anything from the document: SnakeYAML safe constructor with all tags untrusted, alias and depth caps, a single
 * document, duplicate keys refused, 5 MB and 1,000 services at most (NFR-06, NFR-05). Every plain YAML scalar is a
 * string (only null is special), so keys and names such as {@code no}, {@code on} or {@code 1e3} stay as written.
 */
@Component
public class ImportDocumentParser {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_SERVICES = 1000;
    static final int MAX_ALIASES = 50;
    static final int MAX_DEPTH = 50;

    private static final Set<String> TOP = Set.of("apiVersion", "kind", "services");
    private static final Set<String> ITEM = Set.of("key", "name", "owningTeam", "tier", "dependsOn", "onCall", "runbooks", "alertMatch");
    private static final Set<String> ON_CALL = Set.of("tool", "serviceId", "escalationPolicyId");
    private static final Set<String> RUNBOOK = Set.of("title", "url", "steps");
    private static final Set<String> ALERT = Set.of("label", "value");

    /** Resolves only null implicitly; everything else stays a string. */
    private static final class StringsOnlyResolver extends Resolver {
        @Override
        protected void addImplicitResolvers() {
            addImplicitResolver(Tag.NULL, NULL, "~nN\0");
            addImplicitResolver(Tag.NULL, EMPTY, null);
        }
    }

    private final JsonMapper json = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public List<ServiceSpec> parse(byte[] body, String contentType) {
        if (body == null || body.length == 0) {
            throw new ImportParseException(Kind.INVALID, "The import file is empty");
        }
        if (body.length > MAX_BYTES) {
            throw new ImportParseException(Kind.TOO_LARGE, "The import file is larger than 5 MB");
        }
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        boolean isJson = type.contains("json");
        if (!isJson && !type.contains("yaml")) {
            throw new ImportParseException(Kind.UNSUPPORTED_MEDIA_TYPE, "Send the file as application/yaml or application/json");
        }
        String text = decode(body);
        Object root = isJson ? readJson(text) : readYaml(text);
        return bind(root);
    }

    // ------------------------------------------------------------------ reading

    private static String decode(byte[] body) {
        int offset = body.length >= 3 && (body[0] & 0xFF) == 0xEF && (body[1] & 0xFF) == 0xBB && (body[2] & 0xFF) == 0xBF ? 3 : 0;
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body, offset, body.length - offset)).toString();
        } catch (CharacterCodingException e) {
            throw new ImportParseException(Kind.UNSUPPORTED_MEDIA_TYPE, "The import file must be UTF-8 text");
        }
    }

    private static Object readYaml(String text) {
        LoaderOptions lo = new LoaderOptions();
        lo.setAllowDuplicateKeys(false);
        lo.setAllowRecursiveKeys(false);
        lo.setMaxAliasesForCollections(MAX_ALIASES);
        lo.setNestingDepthLimit(MAX_DEPTH);
        lo.setCodePointLimit(MAX_BYTES);
        lo.setTagInspector(new UnTrustedTagInspector());
        DumperOptions dumper = new DumperOptions();
        Yaml yaml = new Yaml(new SafeConstructor(lo), new Representer(dumper), dumper, lo, new StringsOnlyResolver());
        try {
            Iterator<Object> docs = yaml.loadAll(text).iterator();
            if (!docs.hasNext()) {
                throw new ImportParseException(Kind.INVALID, "The import file is empty");
            }
            Object first = docs.next();
            if (docs.hasNext()) {
                throw new ImportParseException(Kind.INVALID, "The import file must contain a single YAML document");
            }
            return first;
        } catch (ImportParseException e) {
            throw e;
        } catch (MarkedYAMLException e) {
            String where = e.getProblemMark() == null ? ""
                    : " at line " + (e.getProblemMark().getLine() + 1) + ", column " + (e.getProblemMark().getColumn() + 1);
            throw new ImportParseException(Kind.INVALID, "Invalid YAML" + where + ": " + safe(e.getProblem()));
        } catch (RuntimeException | StackOverflowError e) {
            throw new ImportParseException(Kind.INVALID, "Invalid YAML: the document is malformed or uses unsupported features");
        }
    }

    private Object readJson(String text) {
        try {
            return json.readValue(text, Object.class);
        } catch (JacksonException e) {
            String where = e.getLocation() == null ? ""
                    : " at line " + e.getLocation().getLineNr() + ", column " + e.getLocation().getColumnNr();
            throw new ImportParseException(Kind.INVALID, "Invalid JSON" + where);
        } catch (RuntimeException | StackOverflowError e) {
            throw new ImportParseException(Kind.INVALID, "Invalid JSON");
        }
    }

    private static String safe(String s) {
        return s == null ? "malformed" : s.replaceAll("[^\\p{Print}]", "?");
    }

    // ------------------------------------------------------------------ binding

    private static List<ServiceSpec> bind(Object root) {
        Map<String, Object> top = object(root, "document");
        rejectUnknown(top, TOP, "document");
        if (!"firebreak/v1".equals(top.get("apiVersion"))) {
            throw invalid("apiVersion must be firebreak/v1");
        }
        if (!"ServiceCatalog".equals(top.get("kind"))) {
            throw invalid("kind must be ServiceCatalog");
        }
        if (!top.containsKey("services") || top.get("services") == null) {
            throw invalid("services is required (use an empty list for none)");
        }
        List<Object> items = list(top.get("services"), "services");
        if (items.size() > MAX_SERVICES) {
            throw new ImportParseException(Kind.TOO_LARGE, "An import may contain at most " + MAX_SERVICES + " services");
        }
        List<ServiceSpec> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            out.add(service(items.get(i), "services[" + i + "]"));
        }
        return out;
    }

    private static ServiceSpec service(Object o, String at) {
        Map<String, Object> m = object(o, at);
        rejectUnknown(m, ITEM, at);
        List<String> dependsOn = strings(m.get("dependsOn"), at + ".dependsOn");
        OnCallSpec onCall = null;
        if (m.get("onCall") != null) {
            Map<String, Object> c = object(m.get("onCall"), at + ".onCall");
            rejectUnknown(c, ON_CALL, at + ".onCall");
            onCall = new OnCallSpec(str(c, "tool", at + ".onCall"), str(c, "serviceId", at + ".onCall"),
                    str(c, "escalationPolicyId", at + ".onCall"));
        }
        List<RunbookSpec> runbooks = new ArrayList<>();
        List<Object> rawRunbooks = list(m.get("runbooks"), at + ".runbooks");
        for (int i = 0; i < rawRunbooks.size(); i++) {
            String p = at + ".runbooks[" + i + "]";
            Map<String, Object> r = object(rawRunbooks.get(i), p);
            rejectUnknown(r, RUNBOOK, p);
            runbooks.add(new RunbookSpec(str(r, "title", p), str(r, "url", p), strings(r.get("steps"), p + ".steps")));
        }
        List<AlertMatchSpec> alerts = new ArrayList<>();
        List<Object> rawAlerts = list(m.get("alertMatch"), at + ".alertMatch");
        for (int i = 0; i < rawAlerts.size(); i++) {
            String p = at + ".alertMatch[" + i + "]";
            Map<String, Object> a = object(rawAlerts.get(i), p);
            rejectUnknown(a, ALERT, p);
            alerts.add(new AlertMatchSpec(str(a, "label", p), str(a, "value", p)));
        }
        return new ServiceSpec(str(m, "key", at), str(m, "name", at), str(m, "owningTeam", at), str(m, "tier", at),
                dependsOn, onCall, runbooks, alerts);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object o, String at) {
        if (!(o instanceof Map<?, ?> m)) {
            throw invalid(at + " must be a mapping");
        }
        for (Object k : m.keySet()) {
            if (!(k instanceof String)) {
                throw invalid(at + " has a non-text key");
            }
        }
        return (Map<String, Object>) m;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o, String at) {
        if (o == null) {
            return List.of();
        }
        if (!(o instanceof List<?>)) {
            throw invalid(at + " must be a list");
        }
        return (List<Object>) o;
    }

    private static List<String> strings(Object o, String at) {
        List<Object> raw = list(o, at);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            if (!(raw.get(i) instanceof String s)) {
                throw invalid(at + "[" + i + "] must be text");
            }
            out.add(s);
        }
        return out;
    }

    private static String str(Map<String, Object> m, String key, String at) {
        Object v = m.get(key);
        if (v == null) {
            return null;
        }
        if (!(v instanceof String s)) {
            throw invalid(at + "." + key + " must be text");
        }
        return s;
    }

    private static void rejectUnknown(Map<String, Object> m, Set<String> allowed, String at) {
        for (String k : m.keySet()) {
            if (!allowed.contains(k)) {
                throw invalid("Unknown field '" + safe(k.length() > 50 ? k.substring(0, 50) : k) + "' in " + at);
            }
        }
    }

    private static ImportParseException invalid(String message) {
        return new ImportParseException(Kind.INVALID, message);
    }
}
