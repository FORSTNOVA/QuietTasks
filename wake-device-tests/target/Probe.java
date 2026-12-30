package dev.forstnova.qwtarget;

import android.os.*;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.database.Cursor;
import android.util.Log;
import android.widget.TextView;

public final class Probe {
    static void emit(String event) {
        Log.i("QuietWakeTest", "target "+event+" pid="+android.os.Process.myPid());
    }
    public static class Page extends Activity {
        @Override public void onCreate(Bundle b) {
            super.onCreate(b);
            String action=getIntent().getAction();
            emit("page "+action);
            TextView view=new TextView(this);
            view.setTextSize(22); view.setGravity(17); view.setText("静驻测试\n"+action);
            setContentView(view);
        }
    }
    public static class Worker extends Service {
        @Override public IBinder onBind(Intent i){emit("bound "+i.getAction());return new Binder();}
        @Override public int onStartCommand(Intent i,int f,int n) {
            emit("service started");stopSelf(n);return START_NOT_STICKY;
        }
    }
    public static class Delivery extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent i) {
            emit("received "+i.getAction());
            if(!"dev.forstnova.qwtarget.PUSH_DELIVERY".equals(i.getAction())) return;
            NotificationManager n=c.getSystemService(NotificationManager.class);
            if(!n.areNotificationsEnabled()) throw new IllegalStateException("Test notifications disabled");
            n.createNotificationChannel(new NotificationChannel("audit","本机通知测试",NotificationManager.IMPORTANCE_LOW));
            Intent page=new Intent(c,Page.class).setAction("dev.forstnova.qwtarget.OPEN_NOTICE");
            PendingIntent p=PendingIntent.getActivity(c,0,page,PendingIntent.FLAG_IMMUTABLE);
            n.notify(501,new Notification.Builder(c,"audit")
                    .setContentTitle("QuietWake 050 测试通知").setContentText("本地模拟投递 · 点击验证跳转")
                    .setContentIntent(p).setAutoCancel(true).setSmallIcon(android.R.drawable.ic_dialog_info).build());
            emit("notification posted");
        }
    }
    public static class Store extends ContentProvider {
        @Override public boolean onCreate(){emit("provider initialized");return true;}
        @Override public Bundle call(String method,String arg,Bundle extra) {
            emit("provider call");
            Bundle b=new Bundle(); b.putInt("id",501);return b;
        }
        @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o){throw new UnsupportedOperationException();}
        @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
        @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
        @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
        @Override public String getType(Uri u){throw new UnsupportedOperationException();}
    }
}
