package dev.forstnova.qwsource;

import android.os.*;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.util.Log;
import android.widget.TextView;

public final class Probe {
    static final String TARGET="dev.forstnova.qwtarget";
    static void emit(String event) {
        Log.i("QuietWakeTest", "source "+event+" pid="+android.os.Process.myPid());
    }
    static Intent route(String action,String cls) {
        return new Intent(TARGET+"."+action).setClassName(TARGET,TARGET+".Probe$"+cls);
    }
    static void request(Context c,String which) {
        ActivityManager.RunningAppProcessInfo info=new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(info);
        emit("request "+which+" importance="+info.importance);
        switch(which){
            case "bind":
            case "auth":
                boolean ok=c.bindService(route(which.equals("bind")?"WORK":"AUTH_CALLBACK","Worker"),new ServiceConnection(){
                    public void onServiceConnected(ComponentName n,IBinder b){emit("bind ok");c.unbindService(this);}
                    public void onServiceDisconnected(ComponentName n){emit("disconnect");}
                },Context.BIND_AUTO_CREATE);
                emit("bind result="+ok); break;
            case "start":
                try {emit("start result="+c.startService(route("WORK","Worker")));}
                catch (IllegalStateException e){Log.e("QuietWakeTest","start rejected by OS",e);} break;
            case "provider":
                try {
                    Bundle b=c.getContentResolver().call(Uri.parse("content://dev.forstnova.qwtarget.store"),"test",null,null);
                    emit("provider result="+b.getInt("id"));
                } catch (IllegalArgumentException e){Log.e("QuietWakeTest","provider rejected by OS",e);}
                break;
            case "push":
            case "broadcast":
                c.sendBroadcast(route(which.equals("push")?"PUSH_DELIVERY":"EVENT","Delivery").addFlags(0x01000000));break;
            default: throw new IllegalArgumentException(which);
        }
    }
    public static class Drive extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent i) {
            String which=i.getStringExtra("which");
            PendingResult pending=goAsync();
            Handler h=new Handler(Looper.getMainLooper());
            h.postDelayed(()->{
                request(c.getApplicationContext(),which);
                h.postDelayed(pending::finish,1800);
            },850);
        }
    }
    public static class Start extends Activity {
        @Override public void onCreate(Bundle b) {
            super.onCreate(b);
            TextView text=new TextView(this);text.setText("静驻 · 跨应用调用测试");text.setGravity(17);setContentView(text);
            String kind=getIntent().getStringExtra("which");
            new Handler(Looper.getMainLooper()).postDelayed(()->{
                emit("foreground "+kind);
                switch(kind){
                    case "link": startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("quietwaketest://open/item")).setPackage(TARGET));break;
                    case "send": startActivity(route("TEST","Page").setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"QuietWake test"));break;
                    case "settings": startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+TARGET)));break;
                    case "market": startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("market://details?id=com.android.chrome")).setPackage("com.android.vending"));break;
                    default: request(getApplicationContext(),kind);
                }
            },1000);
        }
    }
}
