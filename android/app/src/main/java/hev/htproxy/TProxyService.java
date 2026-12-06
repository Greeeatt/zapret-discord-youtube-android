package hev.htproxy;

/**
 * JNI entry point expected by the pinned hev-socks5-tunnel Android build.
 * Keep this exact package and class name; JNI_OnLoad registers native methods here.
 */
public final class TProxyService {
    private TProxyService() {}

    static {
        System.loadLibrary("hev-socks5-tunnel");
    }

    public static native boolean TProxyStartService(String configPath, int tunFd);
    public static native boolean TProxyStopService();
    public static native boolean TProxyIsRunning();
    public static native long[] TProxyGetStats();
}
