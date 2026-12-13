package io.github.mki98.dbeaver.wallet;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Bounded wallet ZIP inspection and extraction. No archive content is logged. */
public final class WalletArchive {
    private static final int MAX_ENTRIES = 100;
    private static final long MAX_ENTRY_BYTES = 20L * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 50L * 1024 * 1024;
    private static final Pattern ALIAS = Pattern.compile("(?m)^\\s*([A-Za-z][A-Za-z0-9_.-]*)\\s*=");

    private WalletArchive() {}

    public static List<String> aliases(Path zipPath) throws IOException {
        try (ZipFile zip = new ZipFile(zipPath.toFile())) {
            List<ZipEntry> entries = validate(zip);
            ZipEntry tns = find(entries, "tnsnames.ora");
            if (tns == null) throw new IOException("Wallet ZIP has no tnsnames.ora file.");
            String content = new String(readBounded(zip.getInputStream(tns), MAX_ENTRY_BYTES), StandardCharsets.UTF_8);
            List<String> result = new ArrayList<>();
            Matcher matcher = ALIAS.matcher(content);
            while (matcher.find()) result.add(matcher.group(1));
            if (result.isEmpty()) throw new IOException("No TNS aliases found in tnsnames.ora.");
            return Collections.unmodifiableList(result);
        }
    }

    public static Path extract(Path zipPath, Path privateRoot) throws IOException {
        Files.createDirectories(privateRoot);
        Path target = privateRoot.resolve(UUID.randomUUID().toString());
        Files.createDirectory(target);
        boolean success = false;
        try (ZipFile zip = new ZipFile(zipPath.toFile())) {
            List<ZipEntry> entries = validate(zip);
            if (find(entries, "tnsnames.ora") == null) throw new IOException("Wallet ZIP has no tnsnames.ora file.");
            long total = 0;
            for (ZipEntry entry : entries) {
                if (entry.isDirectory()) continue;
                // Wallet files can arrive under one enclosing folder; flatten known wallet files.
                String name = Path.of(entry.getName().replace('\\', '/')).getFileName().toString()
                        .toLowerCase(Locale.ROOT);
                Path output = target.resolve(name);
                if (Files.exists(output)) throw new IOException("Duplicate wallet file: " + name);
                byte[] bytes = readBounded(zip.getInputStream(entry), MAX_ENTRY_BYTES);
                total += bytes.length;
                if (total > MAX_TOTAL_BYTES) throw new IOException("Wallet ZIP exceeds 50 MB extraction limit.");
                Files.write(output, bytes);
            }
            success = true;
            return target;
        } finally {
            if (!success) {
                try (var paths = Files.list(target)) {
                    for (Path path : paths.toList()) Files.deleteIfExists(path);
                }
                Files.deleteIfExists(target);
            }
        }
    }

    /** Rebind sqlnet.ora to the private extraction rather than a path from the ZIP creator. */
    public static void configureSqlnet(Path walletDir, boolean externalPasswordStore) throws IOException {
        Path sqlnet = walletDir.resolve("sqlnet.ora");
        String content = Files.exists(sqlnet) ? Files.readString(sqlnet, StandardCharsets.UTF_8) : "";
        Matcher location = Pattern.compile("(?im)^\\s*WALLET_LOCATION\\s*=").matcher(content);
        if (location.find()) {
            int start = location.start();
            int open = content.indexOf('(', location.end());
            int end = open;
            int depth = 0;
            if (open >= 0) {
                for (; end < content.length(); end++) {
                    if (content.charAt(end) == '(') depth++;
                    if (content.charAt(end) == ')' && --depth == 0) { end++; break; }
                }
            } else {
                end = content.indexOf('\n', location.end());
                if (end < 0) end = content.length();
            }
            content = content.substring(0, start) + content.substring(Math.min(end, content.length()));
        }
        String path = walletDir.toAbsolutePath().toString().replace('\\', '/');
        content += "\nWALLET_LOCATION=(SOURCE=(METHOD=FILE)(METHOD_DATA=(DIRECTORY=" + path + ")))\n";
        content = Pattern.compile("(?im)^\\s*SQLNET\\.WALLET_OVERRIDE\\s*=\\s*\\w+\\s*$")
                .matcher(content).replaceAll("");
        content += "SQLNET.WALLET_OVERRIDE=" + (externalPasswordStore ? "TRUE" : "FALSE") + "\n";
        Files.writeString(sqlnet, content, StandardCharsets.UTF_8);
    }

    private static List<ZipEntry> validate(ZipFile zip) throws IOException {
        List<ZipEntry> entries = new ArrayList<>();
        zip.stream().forEach(entries::add);
        if (entries.size() > MAX_ENTRIES) throw new IOException("Wallet ZIP has too many entries.");
        long totalDeclared = 0;
        for (ZipEntry entry : entries) {
            String path = entry.getName().replace('\\', '/');
            if (path.startsWith("/") || path.matches("(?i)^[a-z]:.*") ||
                    List.of(path.split("/")).contains("..") || path.indexOf('\0') >= 0) {
                throw new IOException("Unsafe wallet ZIP entry path.");
            }
            if (!entry.isDirectory()) {
                String name = path.substring(path.lastIndexOf('/') + 1);
                if (!name.matches("[A-Za-z0-9._-]+") || name.endsWith(".") ||
                        name.matches("(?i)^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?$")) {
                    throw new IOException("Unsafe wallet ZIP file name.");
                }
            }
            if (entry.getSize() > MAX_ENTRY_BYTES) throw new IOException("Wallet ZIP entry exceeds 20 MB limit.");
            if (entry.getSize() > 0) totalDeclared += entry.getSize();
            if (totalDeclared > MAX_TOTAL_BYTES) throw new IOException("Wallet ZIP exceeds 50 MB limit.");
        }
        return entries;
    }

    private static ZipEntry find(List<ZipEntry> entries, String fileName) {
        return entries.stream().filter(e -> !e.isDirectory() &&
                (e.getName().replace('\\', '/').toLowerCase(Locale.ROOT).endsWith("/" + fileName) ||
                 e.getName().equalsIgnoreCase(fileName))).findFirst().orElse(null);
    }

    private static byte[] readBounded(InputStream input, long limit) throws IOException {
        try (InputStream in = input; var out = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (out.size() + n > limit) throw new IOException("Wallet ZIP entry exceeds extraction limit.");
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
    }
}
