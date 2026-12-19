package com.machining.aps.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class StaticNavigationTest {
    private static final Pattern NAV_HREF = Pattern.compile("href:\\s*['\"]([^'\"]+\\.html)['\"]");
    private static final Pattern RESOURCE_TAG = Pattern.compile("<(script|link)\\b([^>]*)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern RESOURCE_ATTR = Pattern.compile("\\b(src|href)\\s*=\\s*['\"]([^'\"]+)['\"]", Pattern.CASE_INSENSITIVE);
    private static final Pattern STYLESHEET_REL = Pattern.compile("\\brel\\s*=\\s*['\"][^'\"]*stylesheet[^'\"]*['\"]", Pattern.CASE_INSENSITIVE);

    @Test
    void everyInternalNavigationTargetAndPageAssetExists() throws IOException {
        Path staticRoot = Path.of("src", "main", "resources", "static").toAbsolutePath().normalize();
        String commonJs = Files.readString(staticRoot.resolve("common.js"), StandardCharsets.UTF_8);
        Matcher matcher = NAV_HREF.matcher(commonJs);
        List<String> missing = new ArrayList<>();
        int targets = 0;
        while (matcher.find()) {
            String href = matcher.group(1);
            if (!href.startsWith("/")) continue;
            targets++;
            if (!Files.isRegularFile(resolveReference(staticRoot, null, href))) {
                missing.add(href);
            }
        }

        int assetReferences = 0;
        List<Path> pages;
        try (Stream<Path> files = Files.list(staticRoot)) {
            pages = files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".html"))
                    .toList();
        }
        assertThat(pages).isNotEmpty();
        for (Path page : pages) {
            String html = Files.readString(page, StandardCharsets.UTF_8);
            Matcher tags = RESOURCE_TAG.matcher(html);
            while (tags.find()) {
                String tagName = tags.group(1).toLowerCase(Locale.ROOT);
                String attributes = tags.group(2);
                if ("link".equals(tagName) && !STYLESHEET_REL.matcher(attributes).find()) {
                    continue;
                }
                Matcher attrs = RESOURCE_ATTR.matcher(attributes);
                while (attrs.find()) {
                    String attribute = attrs.group(1).toLowerCase(Locale.ROOT);
                    if ("script".equals(tagName) && !"src".equals(attribute)) continue;
                    if ("link".equals(tagName) && !"href".equals(attribute)) continue;
                    String reference = attrs.group(2).trim();
                    if (!isLocalReference(reference)) continue;
                    assetReferences++;
                    Path resource = resolveReference(staticRoot, page, reference);
                    if (!resource.startsWith(staticRoot) || !Files.isRegularFile(resource)) {
                        missing.add(page.getFileName() + " -> " + reference);
                    }
                }
            }
        }

        assertThat(targets).isGreaterThan(0);
        assertThat(assetReferences).isGreaterThan(0);
        assertThat(missing).as("common.js 导航或 HTML 本地资源中不存在的目标").isEmpty();
    }

    private static boolean isLocalReference(String reference) {
        return !reference.isBlank()
                && !reference.startsWith("//")
                && !reference.startsWith("#")
                && !reference.startsWith("data:")
                && !reference.startsWith("${")
                && !reference.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*");
    }

    private static Path resolveReference(Path staticRoot, Path page, String reference) {
        String path = reference;
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        int fragment = path.indexOf('#');
        if (fragment >= 0) path = path.substring(0, fragment);
        Path resource = path.startsWith("/")
                ? staticRoot.resolve(path.substring(1))
                : page.getParent().resolve(path);
        return resource.normalize();
    }
}
