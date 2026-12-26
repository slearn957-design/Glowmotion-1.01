package com.example.astra;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Only publish a complete file, in the same directory, after the writer has closed. */
public final class ProjectFiles {
    private ProjectFiles() {}
    public static String mediaName(String name) {
        String safe = name == null ? "media" : name.replaceAll("[^A-Za-z0-9._-]", "_");
        if(safe.replace(".","").isEmpty()) safe="media";
        int dot = safe.lastIndexOf('.');
        String ext = dot>=0 && safe.length()-dot<=12 ? safe.substring(dot) : "";
        return safe.length() <= 128 ? safe : safe.substring(0,128-ext.length())+ext;
    }
    public static void commit(InputStream input, File file, long expectedBytes) throws IOException {
        File dir = file.getParentFile();
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())) throw new IOException("Project directory unavailable");
        File staged = File.createTempFile(".import-", ".part", dir);
        try {
            long n = 0;
            try (FileOutputStream out = new FileOutputStream(staged)) {
                byte[] b = new byte[64*1024];
                while (true) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    int len=input.read(b);
                    if(len<0) break;
                    if(len==0) {
                        int one=input.read();
                        if (one<0) break;
                        out.write(one); n++;
                    } else {
                        out.write(b,0,len); n+=len;
                    }
                }
                if(n==0 || (expectedBytes>0 && n!=expectedBytes)) throw new EOFException("Incomplete copy");
                out.getFD().sync();
            }
            if(!staged.renameTo(file)) throw new IOException("Could not commit project file");
        } finally { if (staged.exists()) staged.delete(); }
    }

    public static void writeOrThrow(File file,String json) throws IOException {
        if(!save(file,json)) throw new IOException("Could not write project data");
    }

    public static synchronized boolean save(File file, String json) {
        if(json==null || json.trim().isEmpty()) return false;
        try {
            byte[] data = json.getBytes(StandardCharsets.UTF_8);
            commit(new ByteArrayInputStream(data),file,data.length);
            return true;
        } catch (IOException | SecurityException e) { return false; }
    }
}
