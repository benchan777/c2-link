package app.c2link.check;

import android.app.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class Smoke extends Instrumentation {
    private UiAutomation ui;
    private final ExecutorService encoder = Executors.newSingleThreadExecutor();
    private final List<Future<?>> writes = new ArrayList<>();
    private static final String APP = "app.c2link.monitor";

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle report = new Bundle();
        int code = Activity.RESULT_CANCELED;
        try {
            ui = getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info=ui.getServiceInfo();
            info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                    | android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            ui.setServiceInfo(info);
            test();
            for (Future<?> write : writes) write.get();
            if (writes.size()!=10) throw new AssertionError("Incomplete screenshot set");
            report.putString("checks","passed");
            code = Activity.RESULT_OK;
        } catch (Throwable ex) {
            android.util.Log.e("C2Smoke","Windows "+ui.getWindows());
            dump(ui.getRootInActiveWindow(),0);
            report.putString("failure",android.util.Log.getStackTraceString(ex));
        } finally {
            encoder.shutdown();
            finish(code,report);
        }
    }

    private void shell(String command) throws IOException {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))) {
            while (in.read()!=-1) {}
        }
    }

    private AccessibilityNodeInfo match(AccessibilityNodeInfo node,String label) {
        if (node==null) return null;
        if (node.isVisibleToUser() && (label.contentEquals(String.valueOf(node.getContentDescription()))
                || Arrays.asList(String.valueOf(node.getText()).split("\n")).contains(label))) return node;
        for (int i=0;i<node.getChildCount();i++) {
            AccessibilityNodeInfo found = match(node.getChild(i),label);
            if (found!=null) return found;
        }
        return null;
    }

    private void dump(AccessibilityNodeInfo node,int depth) {
        if (node==null || depth>14) return;
        android.util.Log.e("C2Smoke",node.getPackageName()+" "+node.getText()+" / "+node.getContentDescription());
        for(int i=0;i<node.getChildCount();i++)dump(node.getChild(i),depth+1);
    }

    private void settle() {
        try { ui.waitForIdle(120,1200); } catch (TimeoutException busy) { /* live readings may update */ }
    }

    private AccessibilityNodeInfo expect(String label) throws IOException {
        long deadline = SystemClock.uptimeMillis()+20000;
        long nextScroll = SystemClock.uptimeMillis()+700;
        int retries=0;
        do {
            settle();
            ui.clearCache();
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root!=null && APP.contentEquals(String.valueOf(root.getPackageName()))) {
                AccessibilityNodeInfo found = match(root,label);
                if (found!=null) return found;
                if ("Apply".equals(label) && SystemClock.uptimeMillis()>nextScroll) {
                    shell("input swipe 498 1610 498 600 300");
                    nextScroll=SystemClock.uptimeMillis()+900;
                }
            } else if (retries<3 && match(root,"System UI isn't responding")!=null
                    && "android".contentEquals(String.valueOf(root.getPackageName()))) {
                AccessibilityNodeInfo wait = match(root,"Wait");
                if (wait!=null) {
                    retries++;
                    if (!wait.performAction(AccessibilityNodeInfo.ACTION_CLICK)) click(wait);
                    deadline=SystemClock.uptimeMillis()+20000;
                }
            }
        } while (SystemClock.uptimeMillis()<deadline);
        throw new AssertionError("Missing control: "+label);
    }

    private void click(AccessibilityNodeInfo node) {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (bounds.isEmpty()) throw new AssertionError("Empty control bounds");
        long down=SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
            MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,
                    bounds.centerX(),Math.min(bounds.top+55,bounds.centerY()),0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try {
                if (!ui.injectInputEvent(e,true)) throw new AssertionError("Tap failed");
            } finally { e.recycle(); }
        }
    }
    private void tap(String label) throws IOException {
        AccessibilityNodeInfo node=expect(label);
        // Text and icon nodes are often nested under the actionable Compose parent.
        for (AccessibilityNodeInfo target=node;target!=null;target=target.getParent()) {
            if (target.isClickable() && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
        }
        click(node);
    }

    private void rotate(boolean landscape) throws IOException {
        shell("wm user-rotation lock "+(landscape ? 1 : 0));
        long limit=SystemClock.uptimeMillis()+20000;
        Rect bounds=new Rect();
        do {
            settle();
            ui.clearCache();
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if (root==null || !APP.contentEquals(String.valueOf(root.getPackageName()))) continue;
            root.getBoundsInScreen(bounds);
            if (!bounds.isEmpty() && (bounds.width()>bounds.height())==landscape
                    && match(root,"Clear")!=null && match(root,"Back")!=null) {
                settle();
                return;
            }
        } while(SystemClock.uptimeMillis()<limit);
        throw new AssertionError("Viewer did not finish rotating: "+bounds);
    }

    private void capture(String name,String label) throws Exception {
        expect(label);
        settle();
        Bitmap image=ui.takeScreenshot();
        if (image==null) throw new AssertionError("Screenshot failed: "+name);
        boolean landscape=image.getWidth()>image.getHeight();
        if (landscape!=name.equals("landscape")) throw new AssertionError("Wrong orientation: "+name);
        File file=new File(getContext().getFilesDir(),name+".png");
        // Acquire each frame before continuing. Compression and disk I/O can overlap the next tap.
        writes.add(encoder.submit(new Callable<Void>() { public Void call() throws IOException {
            try (OutputStream out=new BufferedOutputStream(new FileOutputStream(file))) {
                if (!image.compress(Bitmap.CompressFormat.PNG,100,out)) throw new IOException(name);
            } finally { image.recycle(); }
            return null;
        }}));
    }

    private void test() throws Exception {
        capture("monitor","Scan");
        tap("Settings"); capture("drawer","Appearance");
        tap("Appearance"); tap("Wallpaper colors"); tap("Close settings");
        shell("cmd uimode night yes; wm size 1080x2340; wm density 480");
        expect("Scan"); tap("5m"); capture("compact","5m");
        tap("Recordings"); tap("Select"); tap("Select all"); capture("selected","Clear selection");
        tap("Clear selection"); tap("Recording"); expect("Export CSV"); capture("expanded","Rename");
        tap("Open graph"); tap("›"); tap("Ref"); capture("viewer","Clear");
        tap("Chart"); tap("Raw"); expect("Smooth"); tap("Apply");
        rotate(true); capture("landscape","Clear");
        rotate(false);
        tap("Back"); tap("Recordings"); tap("USB recordings & diagnostics");
        capture("usb","Check slots");
        shell("input keyevent 4"); tap("Monitor");
        shell("wm density 420; cmd uimode night no; settings put system font_scale 1.4");
        capture("larger","Scan");
        shell("wm density 200"); capture("tablet","Scan");
    }
}
