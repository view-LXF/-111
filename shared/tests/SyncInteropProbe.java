import com.echoguard.shared.AuthenticatedSyncCodec;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/** Actual bidirectional Java/Kotlin and C# protocol compatibility probe. */
public class SyncInteropProbe {
    public static void main(String[] args) {
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        String code = "ABCD-EFGH-JKLM-NPQR";
        String decoded = new AuthenticatedSyncCodec(code).decode(args[0], 1000001L);
        if (decoded == null || !decoded.contains("跨端A38"))
            throw new AssertionError("Cannot decode C# envelope");
        System.out.println("KOTLIN_DECODE_PASS=" + decoded);
        System.out.println("JAVA_PACKET=" + new AuthenticatedSyncCodec(code)
            .encode("{\"type\":\"ALERT\",\"transcript\":\"跨端B26\"}", 1000000L));
    }
}
