package io.github.kkami121.codeanalyzer.analysis;

import io.github.kkami121.codeanalyzer.SourceFile;
import io.github.kkami121.codeanalyzer.json.Json;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Explicit analysis policy. Only the CLI searches for a configuration file. */
public final class AnalysisConfig {
    public static final AnalysisConfig DEFAULT = new AnalysisConfig();
    private final EnumSet<Rule> disabled = EnumSet.noneOf(Rule.class);
    private final Map<Rule, Severity> overrides = new EnumMap<>(Rule.class);
    private final List<PathMatcher> exclusions = new ArrayList<>();
    private Severity failOn;

    private AnalysisConfig() {
    }

    public static AnalysisConfig parse(String json) {
        AnalysisConfig config = new AnalysisConfig();
        Map<?, ?> root = object(Json.parse(json), "config");
        for (Map.Entry<?, ?> entry : root.entrySet()) {
            String key = (String) entry.getKey();
            Object value = entry.getValue();
            switch (key) {
                case "failOn":
                    config.failOn = severity(value);
                    break;
                case "exclude":
                    if (!(value instanceof List)) {
                        throw new IllegalArgumentException("exclude must be an array of globs");
                    }
                    for (Object item : (List<?>) value) {
                        if (!(item instanceof String) || ((String) item).isEmpty()) {
                            throw new IllegalArgumentException("Expected a nonempty exclusion glob");
                        }
                        String glob = SourceFile.normalizePath((String) item);
                        config.addGlob(glob);
                        if (glob.startsWith("**/")) {
                            config.addGlob(glob.substring(3));
                        }
                    }
                    break;
                case "rules":
                    for (Map.Entry<?, ?> setting : object(value, key).entrySet()) {
                        Rule rule = Rule.fromId((String) setting.getKey());
                        Object option = setting.getValue();
                        if (Boolean.FALSE.equals(option)) {
                            config.disabled.add(rule);
                        } else if (!Boolean.TRUE.equals(option)) {
                            config.overrides.put(rule, severity(option));
                        }
                    }
                    break;
                default:
                    throw new IllegalArgumentException("Unknown config option: " + key);
            }
        }
        return config;
    }

    private void addGlob(String glob) {
        exclusions.add(FileSystems.getDefault().getPathMatcher("glob:" + glob));
    }

    private static Map<?, ?> object(Object value, String name) {
        if (!(value instanceof Map)) {
            throw new IllegalArgumentException(name + " must be an object");
        }
        return (Map<?, ?>) value;
    }

    private static Severity severity(Object value) {
        if (!(value instanceof String)) {
            throw new IllegalArgumentException("Expected a severity name");
        }
        return Severity.valueOf(((String) value).toUpperCase(Locale.ROOT));
    }

    public boolean excludes(String name) {
        if (exclusions.isEmpty()) {
            return false;
        }
        Path path = Paths.get(SourceFile.normalizePath(name));
        for (PathMatcher matcher : exclusions) {
            if (matcher.matches(path)) {
                return true;
            }
        }
        return false;
    }

    public Severity failOn() {
        return failOn;
    }

    Finding apply(Finding finding) {
        Rule rule = Rule.fromId(finding.ruleId());
        return disabled.contains(rule) ? null
                : finding.withSeverity(overrides.getOrDefault(rule, finding.severity()));
    }
}
