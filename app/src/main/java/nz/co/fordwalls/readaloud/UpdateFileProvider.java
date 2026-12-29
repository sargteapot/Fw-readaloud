package nz.co.fordwalls.readaloud;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Read-only, grant-only provider confined to verified updater cache files. */
public final class UpdateFileProvider extends ContentProvider {
    static Uri uri(Context c,File file) throws IOException {
        File parent = new File(c.getCacheDir(),"updates").getCanonicalFile();
        if(!parent.equals(file.getCanonicalFile().getParentFile())) throw new SecurityException("Invalid update path");
        return new Uri.Builder().scheme("content").authority(c.getPackageName()+".updates").appendPath(file.getName()).build();
    }
    private File file(Uri uri) throws FileNotFoundException {
        try {
            if(!"content".equals(uri.getScheme()) || !"nz.co.fordwalls.readaloud.updates".equals(uri.getAuthority()) || uri.getPathSegments().size()!=1) throw new IOException();
            File parent=new File(getContext().getCacheDir(),"updates").getCanonicalFile();
            File f=new File(parent,uri.getLastPathSegment()).getCanonicalFile();
            if(!parent.equals(f.getParentFile()) || !f.getName().endsWith(".apk") || !f.isFile()) throw new IOException();
            return f;
        }catch(IOException e){throw new FileNotFoundException("Update unavailable");}
    }
    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri uri){return "application/vnd.android.package-archive";}
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if(!"r".equals(mode))throw new FileNotFoundException("Read only");
        return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort) {
        try {File f=file(uri);String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
            MatrixCursor cursor=new MatrixCursor(columns);Object[] row=new Object[columns.length];
            for(int i=0;i<columns.length;i++){if(OpenableColumns.DISPLAY_NAME.equals(columns[i]))row[i]=f.getName();else if(OpenableColumns.SIZE.equals(columns[i]))row[i]=f.length();}
            cursor.addRow(row);return cursor;
        } catch(FileNotFoundException e){return null;}
    }
    @Override public Uri insert(Uri u,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues values,String s,String[] args){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] args){throw new UnsupportedOperationException();}
}
