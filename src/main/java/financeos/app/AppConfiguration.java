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
        var service=new AppService(AppStore.objects(key -> new ObjectStorageStateStore(bucket,key,iam)),
                Base64.getDecoder().decode(required("FINANCEOS_APP_SIGNING_KEY")),Clock.systemUTC(),
                ChatAccess.configured(Long.parseLong(required("FINANCEOS_VK_USER_ID"))),
                Long.parseLong(required("FINANCEOS_VK_CHAT_PEER_ID")));
        String personal=System.getenv("FINANCEOS_APP_PERSONAL_BUCKET");
        if(personal!=null && !personal.isBlank()) service.personal(()->{
            var value=new ObjectStorageStateStore(personal,"read-v1/main.json",iam).load()
                    .orElseThrow(()->new AppService.Failure(503,"personal_snapshot_pending"));
            if(value.bytes().length>4*1024*1024)throw new AppService.Failure(503,"stored_data_too_large");
            var node=new com.fasterxml.jackson.databind.ObjectMapper().readTree(value.bytes());
            if(!node.isObject() || !AppService.MAIN.equals(node.path("budgetId").asText()) || !node.path("readOnly").asBoolean())
                throw new AppService.Failure(503,"stored_data_invalid");
            return (com.fasterxml.jackson.databind.node.ObjectNode)node;
        });
        if("true".equals(System.getenv("FINANCEOS_APP_EDIT_ENABLED")))service.editable(new PrivateAppEditor(Base64.getDecoder().decode(required("FINANCEOS_APP_SIGNING_KEY")),iam));
        return service;
    }
    private static String required(String key) {
        var value=System.getenv(key);
        if(value==null || value.isBlank()) throw new IllegalStateException("App configuration missing: "+key);
        return value;
    }
}
