package org.example.ai_agent.common.storage;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.common.exception.ExternalDependencyException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 自托管本地卷文档存储实现（通过 app.storage.type=local 启用）。
 * 严格防护路径穿越与符号链接逃逸，使用同目录临时文件原子落盘，所有下载均经后端鉴权流式返回。
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "app.storage", name = "type", havingValue = "local")
public class LocalFileStorageService implements OssService {

    public static final String LOCAL_URL_SCHEME = "local://";
    private static final DateTimeFormatter DATE_DIR_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final StorageProperties storageProperties;
    private Path rootDir;

    public LocalFileStorageService(StorageProperties storageProperties) {
        this.storageProperties = storageProperties;
    }

    @PostConstruct
    public void init() {
        ensureRootDir();
        log.info("本地文档卷存储初始化完成");
    }

    @Override
    public Mono<String> uploadFile(String fileName, InputStream inputStream, Long fileSize, String contentType) {
        return Mono.fromCallable(() -> {
            String objectKey = generateObjectKey(fileName);
            writeAtomically(objectKey, inputStream);
            log.info("本地文件保存成功: declaredSize={}", fileSize);
            return objectKey;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<OssFileInfo> uploadKnowledgeDocument(Long knowledgeBaseId,
                                                     String fileName,
                                                     InputStream inputStream,
                                                     Long fileSize,
                                                     String contentType) {
        return Mono.fromCallable(() -> {
            if (knowledgeBaseId == null || knowledgeBaseId <= 0) {
                throw new IllegalArgumentException("知识库ID必须为正数");
            }
            String objectKey = generateKnowledgeDocumentKey(knowledgeBaseId, fileName);
            long writtenBytes = writeAtomically(objectKey, inputStream);
            long resolvedSize = fileSize != null && fileSize >= 0 ? fileSize : writtenBytes;
            String url = getFileUrl(objectKey);
            log.info("本地知识库文档保存成功: knowledgeBaseId={}, size={}", knowledgeBaseId, writtenBytes);
            return new OssFileInfo(objectKey, url, resolvedSize, contentType);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public String getFileUrl(String ossPath) {
        if (!StringUtils.hasText(ossPath)) {
            return null;
        }
        return LOCAL_URL_SCHEME + normalizeObjectKey(ossPath);
    }

    @Override
    public Mono<Boolean> deleteFile(String ossPath) {
        return Mono.fromCallable(() -> {
            if (!StringUtils.hasText(ossPath)) {
                return true;
            }
            Path target = resolveSafePath(ossPath, false);
            try {
                Path parent = realPathInsideRoot(target.getParent());
                boolean existed = Files.deleteIfExists(parent.resolve(target.getFileName()));
                if (existed) {
                    log.info("本地文档删除成功");
                }
                return true;
            } catch (NoSuchFileException e) {
                return true;
            } catch (IOException e) {
                log.error("本地文档删除失败: errorType={}", e.getClass().getSimpleName());
                return false;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<InputStream> getFileInputStream(String ossPath) {
        return Mono.fromCallable(() -> {
            Path target = resolveSafePath(ossPath, true);
            if (!Files.isRegularFile(target)) {
                throw new ExternalDependencyException("local-storage", "get file",
                        new IOException("本地存储文件不存在: " + ossPath));
            }
            try {
                return Files.newInputStream(target);
            } catch (IOException e) {
                throw new ExternalDependencyException("local-storage", "get file", e);
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private long writeAtomically(String objectKey, InputStream inputStream) {
        if (inputStream == null) {
            throw new IllegalArgumentException("上传文件流不能为空");
        }
        Path target = resolveSafePath(objectKey, false);
        Path parent = target.getParent();
        Path tempFile = null;
        try {
            Files.createDirectories(parent);
            realPathInsideRoot(parent);
            tempFile = Files.createTempFile(parent, ".upload-", ".tmp");
            long copied = Files.copy(inputStream, tempFile, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
            tempFile = null;
            return copied;
        } catch (IOException e) {
            throw new ExternalDependencyException("local-storage", "write file", e);
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                    // best effort cleanup
                }
            }
        }
    }

    private synchronized Path ensureRootDir() {
        if (rootDir != null) {
            return rootDir;
        }
        String configured = storageProperties.getLocalRoot();
        if (!StringUtils.hasText(configured)) {
            throw new IllegalStateException("app.storage.local-root 不能为空");
        }
        Path candidate = Path.of(configured.trim()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(candidate);
            rootDir = candidate.toRealPath();
            return rootDir;
        } catch (IOException e) {
            throw new IllegalStateException("无法初始化本地文档存储目录: " + candidate, e);
        }
    }

    Path resolveSafePath(String rawObjectKey, boolean requireExistingRealPath) {
        Path root = ensureRootDir();
        String normalizedKey = normalizeObjectKey(rawObjectKey);
        Path target = root.resolve(normalizedKey).normalize();
        if (!target.startsWith(root) || target.equals(root)) {
            throw new SecurityException("非法存储路径：禁止越出本地存储根目录");
        }
        if (requireExistingRealPath && Files.exists(target)) {
            try {
                return realPathInsideRoot(target);
            } catch (IOException e) {
                throw new ExternalDependencyException("local-storage", "verify path", e);
            }
        }
        return target;
    }

    private Path realPathInsideRoot(Path path) throws IOException {
        Path realPath = path.toRealPath();
        if (!realPath.startsWith(ensureRootDir())) {
            throw new SecurityException("非法存储路径：禁止通过符号链接越出根目录");
        }
        return realPath;
    }

    private String normalizeObjectKey(String rawKey) {
        if (!StringUtils.hasText(rawKey)) {
            throw new IllegalArgumentException("存储路径不能为空");
        }
        String key = rawKey.trim();
        if (key.startsWith(LOCAL_URL_SCHEME)) {
            key = key.substring(LOCAL_URL_SCHEME.length());
        }
        key = key.replace('\\', '/');
        if (key.indexOf('\0') >= 0 || key.startsWith("/") || key.contains(":")) {
            throw new SecurityException("非法存储路径：包含不允许的字符或绝对路径前缀");
        }
        for (String segment : key.split("/")) {
            if ("..".equals(segment) || ".".equals(segment)) {
                throw new SecurityException("非法存储路径：禁止路径穿越段");
            }
        }
        return key;
    }

    private String generateObjectKey(String fileName) {
        String dateStr = LocalDateTime.now().format(DATE_DIR_FMT);
        String uuid = UUID.randomUUID().toString().replace("-", "");
        String ext = safeExtension(fileName);
        return String.format("files/%s/%s%s", dateStr, uuid, ext);
    }

    private String generateKnowledgeDocumentKey(Long knowledgeBaseId, String fileName) {
        String prefix = StringUtils.hasText(storageProperties.getKnowledgeBasePrefix())
                ? storageProperties.getKnowledgeBasePrefix().trim()
                : "knowledge-base/";
        if (!prefix.endsWith("/")) {
            prefix = prefix + "/";
        }
        String dateStr = LocalDateTime.now().format(DATE_DIR_FMT);
        String uuid = UUID.randomUUID().toString().replace("-", "");
        String ext = safeExtension(fileName);
        return String.format("%skb_%d/%s/%s%s", prefix, knowledgeBaseId, dateStr, uuid, ext);
    }

    private String safeExtension(String fileName) {
        if (!StringUtils.hasText(fileName) || !fileName.contains(".")) {
            return "";
        }
        String ext = fileName.substring(fileName.lastIndexOf(".")).replaceAll("[^A-Za-z0-9.]", "");
        return ext.length() > 16 ? ext.substring(0, 16) : ext;
    }
}
