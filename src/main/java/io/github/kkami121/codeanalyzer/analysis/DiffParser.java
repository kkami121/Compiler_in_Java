package io.github.kkami121.codeanalyzer.analysis;

import io.github.kkami121.codeanalyzer.SourceFile;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Added lines on the new side of a unified diff. No paths are opened. */
public final class DiffParser {
    private static final Pattern HUNK = Pattern.compile(
            "@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*");
    private final Map<String, NavigableMap<Integer, Integer>> ranges = new LinkedHashMap<>();

    private DiffParser() {
    }

    public static DiffParser parse(String patch) {
        DiffParser result = new DiffParser();
        String[] lines = patch.split("\\r?\\n", -1);
        String path = null;
        boolean header = false;
        boolean awaitingGitBody = false;
        boolean awaitingHunk = false;
        int oldLeft = 0;
        int newLeft = 0;
        int next = 0;
        for (int i = 0; i < lines.length; i++) {
            String s = lines[i];
            if (awaitingHunk && !s.startsWith("@@")) {
                throw invalid(i);
            }
            if (s.startsWith("\\ No newline at end of file")) {
                continue;
            }
            if (oldLeft > 0 || newLeft > 0) {
                if (s.isEmpty()) {
                    throw invalid(i);
                }
                switch (s.charAt(0)) {
                    case '+':
                        if (path != null) {
                            result.add(path, next);
                        }
                        newLeft--;
                        next++;
                        break;
                    case '-':
                        oldLeft--;
                        break;
                    case ' ':
                        oldLeft--;
                        newLeft--;
                        next++;
                        break;
                    default:
                        throw invalid(i);
                }
                if (oldLeft < 0 || newLeft < 0) {
                    throw invalid(i);
                }
            } else if (s.startsWith("diff --git ")) {
                if (awaitingGitBody) {
                    throw invalid(i);
                }
                awaitingGitBody = true;
                header = false;
                path = null;
            } else if (s.startsWith("--- ")) {
                if (++i >= lines.length || !lines[i].startsWith("+++ ")) {
                    throw invalid(i);
                }
                path = newPath(lines[i].substring(4));
                awaitingGitBody = false;
                header = true;
                awaitingHunk = true;
            } else if (s.startsWith("@@")) {
                Matcher hunk = HUNK.matcher(s);
                if (!header || !hunk.matches()) {
                    throw invalid(i);
                }
                oldLeft = count(hunk.group(2));
                awaitingHunk = false;
                newLeft = count(hunk.group(4));
                next = Integer.parseInt(hunk.group(3));
                if (newLeft > 0 && (path == null || next == 0 || next > Integer.MAX_VALUE - newLeft)) {
                    throw invalid(i);
                }
            } else if (!s.isEmpty()) {
                if (header || !metadata(s)) {
                    throw invalid(i);
                }
                // Mode-only, binary and pure rename/copy patches have no textual hunks.
                if (s.startsWith("new mode ") || s.startsWith("new file mode ") || s.startsWith("deleted file mode ")
                        || s.startsWith("rename to ") || s.startsWith("copy to ") || s.startsWith("Binary files ")) {
                    awaitingGitBody = false;
                }
            }
        }
        if (awaitingGitBody || awaitingHunk || oldLeft != 0 || newLeft != 0) {
            throw invalid(lines.length);
        }
        return result;
    }

    private static int count(String s) {
        return s == null ? 1 : Integer.parseInt(s);
    }

    private static boolean metadata(String s) {
        return s.startsWith("index ") || s.startsWith("old mode ") || s.startsWith("new mode ")
                || s.startsWith("new file mode ") || s.startsWith("deleted file mode ")
                || s.startsWith("similarity index ") || s.startsWith("dissimilarity index ")
                || s.startsWith("rename from ") || s.startsWith("rename to ")
                || s.startsWith("copy from ") || s.startsWith("copy to ") || s.startsWith("Binary files ");
    }

    private static IllegalArgumentException invalid(int index) {
        return new IllegalArgumentException("Invalid or truncated unified diff at line " + (index + 1));
    }

    private static String newPath(String header) {
        String path = header.split("\t", 2)[0];
        if (path.startsWith("\"")) {
            path = unquote(path);
        }
        if (path.equals("/dev/null")) {
            return null;
        }
        if (path.startsWith("b/")) {
            path = path.substring(2);
        }
        path = SourceFile.normalizePath(path);
        if (path.isEmpty() || path.startsWith("/") || path.matches("^[A-Za-z]:.*")
                || ("/" + path + "/").contains("/../")) {
            throw new IllegalArgumentException("Expected repository-relative diff path");
        }
        return path;
    }

    // Git quotes non-ASCII file names using octal UTF-8 bytes by default.
    private static String unquote(String path) {
        int end = path.length() - 1;
        if (end == 0 || path.charAt(end) != '"') {
            throw new IllegalArgumentException("Unclosed quoted diff path");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] bytes = path.substring(1, end).getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i];
            if (b == '\\') {
                if (++i >= bytes.length) {
                    throw new IllegalArgumentException("Incomplete path escape");
                }
                b = bytes[i];
                if (b >= '0' && b <= '3' && i + 2 < bytes.length) {
                    b = Integer.parseInt(new String(bytes, i, 3, StandardCharsets.US_ASCII), 8);
                    i += 2;
                } else if (b == 't') {
                    b = '\t';
                } else if (b != '"' && b != '\\') {
                    throw new IllegalArgumentException("Unsupported path escape");
                }
            }
            out.write(b);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private void add(String path, int line) {
        NavigableMap<Integer, Integer> file = ranges.computeIfAbsent(path, k -> new TreeMap<>());
        Map.Entry<Integer, Integer> last = file.lastEntry();
        if (last != null && line <= last.getValue()) {
            throw new IllegalArgumentException("Overlapping or unordered diff hunks");
        }
        int start = last != null && last.getValue() + 1 == line ? last.getKey() : line;
        file.put(start, line);
    }

    /** Files with at least one added line. */
    public Set<String> paths() {
        return Collections.unmodifiableSet(ranges.keySet());
    }

    /** Inclusive start line to inclusive end line, in ascending order. */
    public NavigableMap<Integer, Integer> ranges(String path) {
        NavigableMap<Integer, Integer> file = ranges.get(SourceFile.normalizePath(path));
        return file == null ? Collections.emptyNavigableMap() : Collections.unmodifiableNavigableMap(file);
    }

    public boolean overlaps(String path, int line, int endLine) {
        Map.Entry<Integer, Integer> range = ranges(path).floorEntry(endLine);
        return range != null && range.getValue() >= line;
    }
}
