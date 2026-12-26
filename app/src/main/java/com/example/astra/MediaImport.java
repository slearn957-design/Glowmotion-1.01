package com.example.astra;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.util.UUID;

public final class MediaImport {
    private MediaImport() {}

    private static String name(ContentResolver resolver, Uri uri, String hint) {
        if (hint == null || hint.trim().isEmpty()) {
            try (Cursor c = resolver.query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
                if (c != null && c.moveToFirst()) hint = c.getString(0);
            } catch (RuntimeException ignored) {}
        }
        String result=ProjectFiles.mediaName(hint==null?uri.getLastPathSegment():hint);
        if (result.lastIndexOf('.')<=0) {
            try {
                String ext=MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(uri));
                if(ext!=null) result += "."+ext;
            } catch(RuntimeException ignored) {}
        }
        return result;
    }

    public static Uri copy(Context context, String id, Uri source, String label) {
        ContentResolver resolver=context.getContentResolver();
        try {
            File root=new File(context.getFilesDir(),"glowmation_projects").getCanonicalFile();
            File project=new File(root,id).getCanonicalFile();
            if(!root.equals(project.getParentFile())) return source;
            File media=new File(project,"media");
            File output=new File(media,UUID.randomUUID()+"_"+name(resolver,source,label));
            if ("file".equals(source.getScheme()) && source.getPath()!=null) {
                File input=new File(source.getPath()).getCanonicalFile();
                if(!input.isFile() || input.length()==0L) return source;
                if(input.getPath().startsWith(project.getPath()+File.separator)) return source;
                // A clip reused from another project must survive deletion of that project.
                try (InputStream stream=new FileInputStream(input)) {
                    ProjectFiles.commit(stream,output,input.length());
                }
            } else {
                if(!"content".equals(source.getScheme())) return source;
                try {resolver.takePersistableUriPermission(source,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
                catch (RuntimeException unavailable) { /* copy during the temporary grant */ }
                AssetFileDescriptor asset;
                try { asset=resolver.openAssetFileDescriptor(source,"r"); }
                catch (Exception unavailable) { asset=null; }
                if(asset!=null) {
                    try (AssetFileDescriptor afd=asset; InputStream stream=afd.createInputStream()) {
                        ProjectFiles.commit(stream,output,afd.getDeclaredLength());
                    }
                } else {
                    InputStream raw;
                    try {raw=resolver.openInputStream(source);} catch (Exception unavailable) {raw=null;}
                    if (raw==null) {
                        ParcelFileDescriptor pfd=resolver.openFileDescriptor(source,"r");
                        if(pfd==null) return source;
                        raw=new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                    }
                    try(InputStream in=raw) { ProjectFiles.commit(in,output,-1L); }
                }
            }
            return Uri.fromFile(output);
        } catch (IOException | RuntimeException error) {
            // Preserve the original URI if the provider or storage is temporarily unavailable.
            android.util.Log.w("Glowmotion","Media copy failed; keeping original URI",error);
            return source;
        }
    }
}
