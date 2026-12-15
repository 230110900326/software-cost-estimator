package com.example.estimator.importing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class WorkbookStoreTest {
    @TempDir Path directory;

    @Test
    void assemblesOutOfOrderChunksWithoutUsingAMultipartRequest() throws Exception {
        WorkbookStore store = new WorkbookStore(directory.toString());
        String token = UUID.randomUUID().toString().replace("-", "");
        byte[] first = {1, 2, 3, 4};
        byte[] second = {5, 6, 7};
        store.saveChunk(token, 1, second);
        store.saveChunk(token, 0, first);

        var stored = store.completeChunks(token, "技术方案.docx", 2);

        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7}, Files.readAllBytes(stored.path()));
        assertFalse(Files.exists(directory.resolve(token + ".part.0")));
        assertFalse(Files.exists(directory.resolve(token + ".part.1")));
    }
}
