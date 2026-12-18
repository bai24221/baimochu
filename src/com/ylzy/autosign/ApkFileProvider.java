package com.ylzy.autosign;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 极简 FileProvider：把 cacheDir 里的 APK 以 content:// 形式暴露给系统安装器。
 * （项目零依赖，不用 androidx.core 的 FileProvider）
 */
public class ApkFileProvider extends ContentProvider {
    public static final String SUFFIX = ".apkprovider";

    /** 把缓存的 APK 转成安装器能读的 content:// URI */
    public static Uri uriFor(Context ctx, File f) {
        return new Uri.Builder()
                .scheme("content")
                .authority(ctx.getPackageName() + SUFFIX)
                .appendPath(f.getName())
                .build();
    }

    @Override
    public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains("..")) {
            throw new FileNotFoundException("bad name");
        }
        File f = new File(getContext().getExternalFilesDir(
                android.os.Environment.DIRECTORY_DOWNLOADS), name);
        if (!f.exists()) {
            f = new File(getContext().getCacheDir(), name);
        }
        if (!f.exists()) throw new FileNotFoundException(name);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) { return null; }

    @Override
    public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) { return 0; }
}
