package dev.chainlink.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every translated text exists in English and has the same number of blanks (%s) to fill in. A text that isn't
 * translated yet is fine: the game shows the English one.
 */
class LanguageFilesTest {
    private static final Path DIR = Path.of("..", "src", "main", "resources", "assets", "chainlink", "lang");
    private static final Pattern LINE = Pattern.compile("^\\s*\"([^\"]+)\"\\s*:\\s*\"(.*)\",?\\s*$");

    @Test
    void translationsMatchEnglish() throws IOException {
        Map<String, Integer> english = blanks(DIR.resolve("en_us.json"));
        assertTrue(english.size() > 100);
        List<Path> files;
        try (var list = Files.list(DIR)) {
            files = list.filter(f -> f.toString().endsWith(".json")).toList();
        }
        for (Path f : files) {
            blanks(f).forEach((key, n) -> assertEquals(english.get(key), n, f.getFileName() + ": " + key));
        }
    }

    private static Map<String, Integer> blanks(Path file) throws IOException {
        Map<String, Integer> out = new TreeMap<>();
        for (String line : Files.readAllLines(file)) {
            Matcher m = LINE.matcher(line);
            if (m.matches()) out.put(m.group(1), m.group(2).split("%s", -1).length - 1);
        }
        return out;
    }
}
