package org.example.ai_agent.common.storage;

import org.example.ai_agent.common.exception.ExternalDependencyException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.test.StepVerifier;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;

class LocalFileStorageServiceTest {

    @TempDir
    Path tempDir;

    private LocalFileStorageService storage;

    @BeforeEach
    void setUp() {
        StorageProperties props = new StorageProperties();
        props.setType("local");
        props.setLocalRoot(tempDir.toString());
        props.setKnowledgeBasePrefix("knowledge-base/");
        storage = new LocalFileStorageService(props);
        storage.init();
    }

    @Test
    void uploadReadAndDeleteKnowledgeDocumentLifecycle() throws Exception {
        String content = "# 排障指南\n重启连接池后恢复正常。\n";
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);

        OssService.OssFileInfo info = storage.uploadKnowledgeDocument(
                42L,
                "排障指南.md",
                new ByteArrayInputStream(bytes),
                (long) bytes.length,
                "text/markdown; charset=utf-8"
        ).block();

        assertTrue(info != null && info.ossPath().startsWith("knowledge-base/kb_42/"));
        assertTrue(info.ossPath().endsWith(".md"));
        assertEquals("local://" + info.ossPath(), info.url());
        assertEquals((long) bytes.length, info.fileSize());

        Path storedFile = tempDir.resolve(info.ossPath());
        assertTrue(Files.isRegularFile(storedFile));

        try (InputStream in = storage.getFileInputStream(info.ossPath()).block()) {
            assertEquals(content, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }

        // Delete is idempotent
        StepVerifier.create(storage.deleteFile(info.ossPath()))
                .expectNext(true)
                .verifyComplete();
        assertFalse(Files.exists(storedFile));

        StepVerifier.create(storage.deleteFile(info.ossPath()))
                .expectNext(true)
                .verifyComplete();

        // Reading deleted file fails with ExternalDependencyException
        StepVerifier.create(storage.getFileInputStream(info.ossPath()))
                .expectError(ExternalDependencyException.class)
                .verify();
    }

    @Test
    void deleteIsIdempotentWhenParentIsMissing() {
        StepVerifier.create(storage.deleteFile("missing-directory/entry.md"))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void deleteRequiresParentToResolveInsideVolume(@TempDir Path otherDirectory) throws IOException {
        Path alias = tempDir.resolve("linked-directory");
        try {
            Files.createSymbolicLink(alias, otherDirectory);
        } catch (UnsupportedOperationException | IOException e) {
            abort("当前文件系统未提供目录符号链接权限: " + e.getClass().getSimpleName());
        }
        StepVerifier.create(storage.deleteFile("linked-directory/absent.md"))
                .expectError(SecurityException.class)
                .verify();
    }

    @Test
    void rejectsPathTraversalAndAbsolutePaths() {
        assertThrows(SecurityException.class, () -> storage.resolveSafePath("../outside.txt", false));
        assertThrows(SecurityException.class, () -> storage.resolveSafePath("knowledge-base/../../outside.txt", false));
        assertThrows(SecurityException.class, () -> storage.resolveSafePath("/etc/passwd", false));
        assertThrows(SecurityException.class, () -> storage.resolveSafePath("C:\\Windows\\win.ini", false));
        assertThrows(SecurityException.class, () -> storage.resolveSafePath("bad\0file.md", false));

        StepVerifier.create(storage.getFileInputStream("../secret.txt"))
                .expectError(SecurityException.class)
                .verify();
        StepVerifier.create(storage.deleteFile("../secret.txt"))
                .expectError(SecurityException.class)
                .verify();
    }
}
