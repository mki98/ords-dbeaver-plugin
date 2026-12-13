package io.github.mki98.dbeaver.wallet;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class WalletArchiveTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("wallet-archive-test");
        try {
            Path zip = zip(dir.resolve("good.zip"), Map.of(
                    "Wallet_A/tnsnames.ora", "FIRST = (DESCRIPTION=...)\nSECOND = (DESCRIPTION=...)",
                    "Wallet_A/cwallet.sso", "test",
                    "Wallet_A/sqlnet.ora", "WALLET_LOCATION=(SOURCE=(METHOD=FILE)(METHOD_DATA=(DIRECTORY=C:/old)))\nSSL_SERVER_DN_MATCH=YES\nSQLNET.WALLET_OVERRIDE=FALSE"));
            if (!WalletArchive.aliases(zip).equals(List.of("FIRST", "SECOND"))) throw new AssertionError("aliases");
            Path extracted = WalletArchive.extract(zip, dir.resolve("private"));
            if (!Files.exists(extracted.resolve("tnsnames.ora")) ||
                    !Files.exists(extracted.resolve("cwallet.sso"))) throw new AssertionError("extraction");
            WalletArchive.configureSqlnet(extracted, true);
            String sqlnet = Files.readString(extracted.resolve("sqlnet.ora"));
            if (sqlnet.contains("C:/old") || !sqlnet.contains(extracted.toString().replace('\\', '/')) ||
                    !sqlnet.contains("SQLNET.WALLET_OVERRIDE=TRUE")) throw new AssertionError("sqlnet path");
            Path traversal = zip(dir.resolve("unsafe.zip"), Map.of(
                    "../outside", "bad", "tnsnames.ora", "ALIAS=(DESCRIPTION=...)"));
            expectFailure(() -> WalletArchive.aliases(traversal));
            expectFailure(() -> WalletArchive.extract(traversal, dir.resolve("private")));
            Path alternateStream = zip(dir.resolve("stream.zip"), Map.of(
                    "tnsnames.ora", "ALIAS=(DESCRIPTION=...)", "wallet:stream", "bad"));
            expectFailure(() -> WalletArchive.extract(alternateStream, dir.resolve("private")));
            Path noTns = zip(dir.resolve("missing.zip"), Map.of("cwallet.sso", "test"));
            expectFailure(() -> WalletArchive.aliases(noTns));
            Path oversized = dir.resolve("oversized.zip");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(oversized))) {
                out.putNextEntry(new ZipEntry("tnsnames.ora"));
                byte[] block = new byte[1024 * 1024];
                for (int i = 0; i < 21; i++) out.write(block);
                out.closeEntry();
            }
            expectFailure(() -> WalletArchive.aliases(oversized));
        } finally {
            try (var paths = Files.walk(dir)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("WalletArchiveTest passed");
    }

    private static Path zip(Path path, Map<String, String> files) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var file : files.entrySet()) {
                out.putNextEntry(new ZipEntry(file.getKey()));
                out.write(file.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return path;
    }

    private static void expectFailure(Action action) throws Exception {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Expected rejected ZIP");
    }

    private interface Action { void run() throws Exception; }
}
