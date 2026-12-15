package com.example.estimator.importing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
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

    public Path resolve(String id) {
        if (id == null || !ID_PATTERN.matcher(id).matches()) throw new IllegalArgumentException("上传文件不存在或已过期");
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
}
