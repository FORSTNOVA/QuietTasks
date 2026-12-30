package android.media.session;

public final class MediaSession {
    public static final class Token {
        private final int uid;
        public Token(int uid) { this.uid=uid; }
        public int getUid() { return uid; }
    }
}
