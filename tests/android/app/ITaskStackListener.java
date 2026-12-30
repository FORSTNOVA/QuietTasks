package android.app;
public interface ITaskStackListener {
    void onTaskRemoved(int id);
    void onTaskStackChanged();
}
