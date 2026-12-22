package kmap;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

class Upload {
    static final int MAX_PENDING_PER_SESSION = 64;

    String fileName;
    String contentType;
    Path tmp;

    public Upload(String fileName, String contentType, Path tmp) {
        this.fileName = fileName;
        this.contentType = contentType;
        this.tmp = tmp;
    }

    public String getFileName() {
        return fileName;
    }

    public String getContentType() {
        return contentType;
    }

    public Path getTmp() {
        return tmp;
    }

    void deleteTempFile() {
        if (tmp != null) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
        }
    }

    static Path writeTempUpload(java.io.InputStream in) throws IOException {
        Path path = Files.createTempFile("kmap-upload-", ".tmp");
        try (OutputStream out = Files.newOutputStream(path)) {
            in.transferTo(out);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
            }
            throw e;
        }
        return path;
    }

    @Override
    public String toString() {
        return "Upload{" +
                "fileName='" + fileName + '\'' +
                ", contentType='" + contentType + '\'' +
                '}';
    }

    /**
     * Per-HttpSession container for staged uploads that automatically deletes temporary files
     * when overwritten, cleared after save, evicted, or when the session expires / is invalidated.
     */
    static class SessionUploads implements HttpSessionBindingListener {
        private final LinkedHashMap<String, Upload> entries = new LinkedHashMap<>();

        static SessionUploads getOrCreate(HttpSession session, String attributeKey) {
            synchronized (session) {
                Object existing = session.getAttribute(attributeKey);
                if (existing instanceof SessionUploads su) {
                    return su;
                }
                SessionUploads created = new SessionUploads();
                session.setAttribute(attributeKey, created);
                return created;
            }
        }

        synchronized void put(String name, Upload upload) {
            Upload previous = entries.remove(name);
            if (previous != null && previous != upload) {
                previous.deleteTempFile();
            }
            while (entries.size() >= MAX_PENDING_PER_SESSION) {
                var eldest = entries.entrySet().iterator();
                if (eldest.hasNext()) {
                    Upload evicted = eldest.next().getValue();
                    eldest.remove();
                    evicted.deleteTempFile();
                }
            }
            entries.put(name, upload);
        }

        synchronized Map<String, Upload> snapshot() {
            return Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }

        synchronized void clearAndDeleteFiles() {
            for (Upload upload : entries.values()) {
                upload.deleteTempFile();
            }
            entries.clear();
        }

        @Override
        public void valueUnbound(HttpSessionBindingEvent event) {
            clearAndDeleteFiles();
        }
    }
}
