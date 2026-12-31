package com.muletrace.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * The Content-Security-Policy: a browser runs only our own scripts. Those written inside a page
 * are listed by their hash, worked out at startup, so restart after changing one. An onclick="..."
 * in the HTML does not run; use addEventListener.
 */
final class PagePolicy {

    private static final Pattern INLINE = Pattern.compile("<script>(.*?)</script>", Pattern.DOTALL);

    private PagePolicy() {
    }

    static String build() throws IOException {
        Set<String> hashes = new TreeSet<>();
        for (Resource page : new PathMatchingResourcePatternResolver().getResources("classpath:pages/*.html")) {
            Matcher script = INLINE.matcher(page.getContentAsString(StandardCharsets.UTF_8));
            while (script.find()) {
                // HTML parsers normalize CRLF/CR to LF before computing CSP script hashes
                String body = script.group(1).replace("\r\n", "\n").replace("\r", "\n");
                hashes.add("'sha256-" + sha256(body) + "'");
            }
        }
        return "default-src 'none'; "
                + "script-src 'self' https://unpkg.com/cytoscape@3.30.4/ " + String.join(" ", hashes) + "; "
                + "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; "
                + "font-src https://fonts.gstatic.com; "
                + "img-src 'self' data: blob:; media-src 'self'; connect-src 'self'; "
                + "form-action 'self'; base-uri 'none'; frame-ancestors 'none'";
    }

    private static String sha256(String text) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
