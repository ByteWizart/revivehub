package tel.schich.libdatachannel;

/**
 * Substitui a detecção de arquitetura da libdatachannel-java, que não reconhece o Android
 * ("Cannot identify the JVM's libc"). Carrega direto a biblioteca nativa empacotada no APK.
 */
public final class LibDataChannelArchDetect {
    private static boolean done;

    private LibDataChannelArchDetect() {}

    public static synchronized void initialize() {
        if (done) return;
        String lib = System.getProperty("cellhost.dclib");
        if (lib == null || lib.isEmpty()) throw new IllegalStateException("cellhost.dclib não definido");
        System.load(lib);
        // Funções nativas que o Java do Nukkit pede e a biblioteca Android não traz (versões com padrão neutro).
        String stubs = System.getProperty("cellhost.dcstubs");
        if (stubs != null && !stubs.isEmpty() && new java.io.File(stubs).isFile()) System.load(stubs);
        done = true;
    }
}
