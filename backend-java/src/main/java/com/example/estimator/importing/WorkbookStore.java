package com.example.estimator.importing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class WorkbookStore {
    private static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final Pattern ID_PATTERN = Pattern.compile("[a-f0-9]{32}");
    private final Path root;

    public WorkbookStore(@Value("${app.upload-dir:../data/uploads}") String uploadDir) {
        this.root = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    public StoredFile save(MultipartFile upload) throws IOException {
        if (upload.isEmpty()) throw new IllegalArgumentException("请选择要上传的文件");
        if (upload.getSize() > MAX_BYTES) throw new IllegalArgumentException("文件不能超过 20 MB");
        String original = Path.of(upload.getOriginalFilename() == null ? "source.xlsx" : upload.getOriginalFilename())
                .getFileName().toString();
        String suffix = original.substring(original.lastIndexOf('.') + 1).toLowerCase();
        if (!suffix.equals("xlsx") && !suffix.equals("xlsm") && !suffix.equals("docx")) {
            throw new IllegalArgumentException("仅支持 .xlsx、.xlsm 或 .docx 文件");
        }
        Files.createDirectories(root);
        String id = UUID.randomUUID().toString().replace("-", "");
        Path destination = root.resolve(id + "." + suffix).normalize();
        if (!destination.startsWith(root)) throw new IllegalArgumentException("invalid upload path");
        upload.transferTo(destination);
        return new StoredFile(id, original, destination);
    }

    public void saveChunk(String token, int index, byte[] content) throws IOException {
        validateToken(token);
        if (index < 0 || index >= 10000) throw new IllegalArgumentException("上传分片编号无效");
        if (content == null || content.length == 0) throw new IllegalArgumentException("上传分片不能为空");
        if (content.length > 2 * 1024 * 1024) throw new IllegalArgumentException("单个上传分片不能超过 2 MB");
        Files.createDirectories(root);
        Path part = root.resolve(token + ".part." + index).normalize();
        if (!part.startsWith(root)) throw new IllegalArgumentException("invalid upload path");
        Files.write(part, content);
    }

    public StoredFile completeChunks(String token, String originalName, int totalChunks) throws IOException {
        validateToken(token);
        if (totalChunks < 1 || totalChunks > 10000) throw new IllegalArgumentException("上传分片数量无效");
        String original = Path.of(originalName == null ? "source.xlsx" : originalName).getFileName().toString();
        String suffix = original.substring(original.lastIndexOf('.') + 1).toLowerCase();
        if (!suffix.equals("xlsx") && !suffix.equals("xlsm") && !suffix.equals("docx")) {
            throw new IllegalArgumentException("仅支持 .xlsx、.xlsm 或 .docx 文件");
        }
        Path destination = root.resolve(token + "." + suffix).normalize();
        Path assembled = root.resolve(token + ".assembling").normalize();
        if (!destination.startsWith(root) || !assembled.startsWith(root)) throw new IllegalArgumentException("invalid upload path");
        long total = 0;
        for (int index = 0; index < totalChunks; index++) {
            Path part = root.resolve(token + ".part." + index);
            if (!Files.isRegularFile(part)) throw new IllegalArgumentException("上传尚未完成，请重试");
            total += Files.size(part);
            if (total > MAX_BYTES) throw new IllegalArgumentException("文件不能超过 20 MB");
        }
        try (OutputStream output = Files.newOutputStream(assembled)) {
            for (int index = 0; index < totalChunks; index++) {
                Path part = root.resolve(token + ".part." + index);
                try (InputStream input = Files.newInputStream(part)) { input.transferTo(output); }
            }
        }
        Files.move(assembled, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        for (int index = 0; index < totalChunks; index++) Files.deleteIfExists(root.resolve(token + ".part." + index));
        return new StoredFile(token, original, destination);
    }

    public Path resolve(String id) {
        validateToken(id);
        for (String suffix : new String[]{"xlsx", "xlsm", "docx"}) {
            Path candidate = root.resolve(id + "." + suffix).normalize();
            if (candidate.startsWith(root) && Files.isRegularFile(candidate)) return candidate;
        }
        throw new IllegalArgumentException("上传文件不存在或已过期");
    }

    public void delete(String id) throws IOException {
        Path path = resolve(id);
        Files.deleteIfExists(path);
    }

    public record StoredFile(String id, String originalName, Path path) {}

    private void validateToken(String id) {
        if (id == null || !ID_PATTERN.matcher(id).matches()) throw new IllegalArgumentException("上传文件不存在或已过期");
    }
}
