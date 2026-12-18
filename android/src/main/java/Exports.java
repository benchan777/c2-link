package app.c2link.monitor;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;

public final class Exports extends ContentProvider {
 static File folder(Context c){File f=new File(c.getFilesDir(),"logs");f.mkdirs();return f;}
 static Uri uri(File f){return Uri.parse("content://app.c2link.monitor.export/"+f.getName());}
 private File file(Uri u){
  String n=u.getLastPathSegment();
  if(n==null||!n.matches("C2-(Session|Recording|Automatic|Import|Sync|Merged)-[0-9a-f-]+[.]csv"))throw new SecurityException();
  return new File(folder(getContext()),n);
 }
 public boolean onCreate(){return true;}
 public String getType(Uri u){return "text/csv";}
 public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
  if(!"r".equals(mode))throw new SecurityException();
  return ParcelFileDescriptor.open(file(u),ParcelFileDescriptor.MODE_READ_ONLY);
 }
 public Cursor query(Uri u,String[] columns,String s,String[] args,String order){
  File f=file(u);if(columns==null)columns=new String[]{"_display_name","_size"};
  MatrixCursor c=new MatrixCursor(columns);MatrixCursor.RowBuilder r=c.newRow();
  for(String k:columns){if("_display_name".equals(k))r.add(f.getName());else if("_size".equals(k))r.add(f.length());else r.add(null);}
  return c;
 }
 public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
 public int update(Uri u,ContentValues v,String a,String[] b){throw new UnsupportedOperationException();}
 public int delete(Uri u,String a,String[] b){throw new UnsupportedOperationException();}
}
