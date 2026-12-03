package financeos.app;

import financeos.cloud.*;
import financeos.vk.ChatAccess;
import java.time.Clock;
import java.util.Base64;

public final class AppConfiguration {
    private AppConfiguration() {}
    public static boolean enabled() { return "test".equals(System.getenv("FINANCEOS_APP_MODE")); }
    public static AppService service() {
        if(!enabled()) throw new IllegalStateException("App API not enabled");
        var bucket=required("FINANCEOS_APP_BUCKET");
        var iam=new MetadataIamToken();
        return new AppService(AppStore.objects(key -> new ObjectStorageStateStore(bucket,key,iam)),
                Base64.getDecoder().decode(required("FINANCEOS_APP_SIGNING_KEY")),Clock.systemUTC(),
                ChatAccess.configured(Long.parseLong(required("FINANCEOS_VK_USER_ID"))),
                Long.parseLong(required("FINANCEOS_VK_CHAT_PEER_ID")));
    }
    private static String required(String key) {
        var value=System.getenv(key);
        if(value==null || value.isBlank()) throw new IllegalStateException("App configuration missing: "+key);
        return value;
    }
}
