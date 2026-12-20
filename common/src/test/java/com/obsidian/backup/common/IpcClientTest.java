package com.obsidian.backup.common;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static com.obsidian.backup.common.IpcProtocol.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class IpcClientTest {
    @TempDir Path tmp;
    private static final IpcClient.Logger LOGGER = new IpcClient.Logger() {
        public void info(String message, Object... args) {}
        public void warn(String message, Object... args) {}
        public void error(String message, Object... args) {}
    };

    @Test void legacyRustKeyIsNeverReplaced() throws Exception {
        Path key = Files.createDirectories(tmp.resolve(".obsidian/keys")).resolve("sign.key");
        byte[] raw = new byte[32];
        Files.write(key, raw);
        var error = assertThrows(IOException.class, () -> new EmbeddedBackupEngine(tmp));
        assertTrue(error.getMessage().contains("obsidian.storage_root"));
        assertArrayEquals(raw, Files.readAllBytes(key));
        assertFalse(Files.exists(key.resolveSibling("sign.pub")));
    }

    @Test @DisabledOnOs(OS.WINDOWS)
    void mixedRequestsUseOneReaderAndCallbacksWaitForTick() throws Exception {
        Path socket = tmp.resolve("ipc");
        try (var server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
             var client = new IpcClient(socket.toString(), "口令", LOGGER, 2000, 3000)) {
            server.bind(UnixDomainSocketAddress.of(socket));
            var peer = CompletableFuture.runAsync(() -> {
                try (var channel = server.accept()) {
                    var reader = new BufferedReader(Channels.newReader(channel, UTF_8));
                    var writer = new PrintWriter(Channels.newWriter(channel, UTF_8), true);
                    var auth = read(reader, "auth");
                    assertEquals("口令", auth.getAsJsonObject("params").get("token").getAsString());
                    writer.println("{\"tx_id\":null,\"status\":\"ok\"}");
                    var backup = read(reader, "backup");
                    assertEquals("存档\n第二行", backup.getAsJsonObject("params").get("tag").getAsString());
                    writer.println(ok(backup, "完成"));
                    writer.println(ok(read(reader, "status"), "空闲"));
                    read(reader, "verify");
                    writer.println("{\"tx_id\":\"wrong\",\"status\":\"ok\"}");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            assertTrue(client.connect());
            var callback = new AtomicReference<Response>();
            assertTrue(client.sendRequest(OpCode.BACKUP, paramsBackup("存档\n第二行", true), callback::set));
            assertEquals("空闲", client.sendRequestSync(OpCode.STATUS, paramsStatus()).message);
            assertNull(callback.get());
            client.pollResponses();
            assertEquals("完成", callback.get().message);
            assertEquals("error", client.sendRequestSync(OpCode.VERIFY, paramsVerify(false)).status);
            peer.get(3, TimeUnit.SECONDS);
        }
    }

    @Test @DisabledOnOs(OS.WINDOWS)
    void unresponsiveHandshakeCannotBlockStartupIndefinitely() throws Exception {
        Path socket = tmp.resolve("ipc");
        try (var server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
             var client = new IpcClient(socket.toString(), "token", LOGGER, 100, 3000)) {
            server.bind(UnixDomainSocketAddress.of(socket));
            assertFalse(client.connect());
            assertFalse(client.isConnected());
        }
    }

    private static JsonObject read(BufferedReader reader, String op) throws IOException {
        var request = JsonParser.parseString(reader.readLine()).getAsJsonObject();
        assertEquals(op, request.get("op").getAsString());
        return request;
    }

    private static String ok(JsonObject request, String message) {
        var reply = new JsonObject();
        reply.add("tx_id", request.get("tx_id"));
        reply.addProperty("status", "ok");
        reply.addProperty("message", message);
        return reply.toString();
    }

    @Test @DisabledOnOs(OS.WINDOWS)
    @EnabledIfEnvironmentVariable(named = "OBSIDIAN_SIDECAR_BIN", matches = ".+")
    void realRustBackupWithSeparateSigningKeys() throws Exception {
        String token = UUID.randomUUID().toString();
        Path config = Files.createDirectories(tmp.resolve(".obsidian/config")).resolve("obsidian.yml");
        try (var template = getClass().getResourceAsStream("/obsidian.yml")) {
            Files.writeString(config, new String(template.readAllBytes(), UTF_8).replace("REPLACE_WITH_RANDOM_TOKEN", token));
        }
        Files.writeString(Files.createDirectories(tmp.resolve("world")).resolve("level.dat"), "世界");
        Path keys = tmp.resolve(".obsidian/keys");
        var javaEngine = new EmbeddedBackupEngine(tmp);
        var javaSnapshot = javaEngine.backup("Java", true);
        byte[] original = Files.readAllBytes(keys.resolve("sign.key"));
        Path socket = tmp.resolve(".obsidian/ipc/obsidian.sock");
        var process = new ProcessBuilder(System.getenv("OBSIDIAN_SIDECAR_BIN"),
            "--server-root", tmp.toRealPath().toString())
            .directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
        try (var bad = new IpcClient(socket.toString(), "invalid", LOGGER);
             var client = new IpcClient(socket.toString(), token, LOGGER)) {
            for (int i = 0; i < 200 && process.isAlive() && !Files.exists(socket); i++) Thread.sleep(25);
            assertTrue(Files.exists(socket), "Sidecar failed to start");
            assertFalse(bad.connect());
            assertTrue(client.connect());
            assertEquals("ok", client.sendRequestSync(OpCode.STATUS, paramsStatus()).status);
            var response = client.sendRequestSync(OpCode.BACKUP, paramsBackup("中文标签", false));
            assertEquals("ok", response.status, response.message);
            String id = response.data.get("snapshot_id").getAsString();
            assertTrue(Files.exists(tmp.resolve(".obsidian/store/snapshots/" + id + ".json")));
            assertEquals(1, response.data.get("files_scanned").getAsInt());
            Files.writeString(tmp.resolve("world/level.dat"), "新数据");
            var restore = client.sendRequestSync(OpCode.RESTORE, paramsRestore(id, null, null));
            assertEquals("ok", restore.status, restore.message);
            assertEquals("新数据", Files.readString(tmp.resolve("world/level.dat")));
            try (var staged = Files.list(tmp.resolve(".obsidian/sandbox"))) {
                assertEquals("世界", Files.readString(staged.findFirst().orElseThrow().resolve("world/level.dat")));
            }
            assertEquals(32, Files.size(keys.resolve("sidecar/sign.key")));
            assertArrayEquals(original, Files.readAllBytes(keys.resolve("sign.key")));
            assertEquals("Java", EmbeddedBackupEngine.reader(tmp).loadManifest(javaSnapshot.snapshotId).tag);
        } finally {
            process.destroy();
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly();
        }
    }
}
