package android.os;

public final class ServiceManager {
    public static final IBinder media = new Binder();
    public static final IBinder oiface = new Binder();
    public static IBinder getService(String name) {
        if(name.equals("oplusoiface")) return oiface;
        if(!name.equals("media_session")) throw new AssertionError(name);
        return media;
    }
}
