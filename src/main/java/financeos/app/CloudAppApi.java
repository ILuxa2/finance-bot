package financeos.app;

import com.fasterxml.jackson.databind.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;

/** Public HTTPS transport. No credentials in URL; Yandex strips Authorization. */
public final class CloudAppApi implements Function<CloudAppApi.Request,CloudAppApi.Response> {
    public static final class Request {
        public String httpMethod,body;
        public boolean isBase64Encoded;
        public Map<String,String> headers;
        public Map<String,Object> requestContext;
    }
    public record Response(int statusCode,Map<String,String> headers,String body) {}
    private static final ObjectMapper JSON=new ObjectMapper();
    private final AppService service;
    private final LinkedHashMap<String,long[]> rates=new LinkedHashMap<>();
    public CloudAppApi() { this(AppConfiguration.service()); }
    public CloudAppApi(AppService service) { this.service=service; }
    private synchronized boolean rate(String source) {
        long minute=System.currentTimeMillis()/60000;
        if(source==null || source.length()>100) source="unknown";
        // Bounded per-container guard; deployment concurrency and cloud quotas are also required.
        var entry=rates.get(source);
        if(entry==null || entry[0]!=minute) { entry=new long[]{minute,0}; rates.put(source,entry); }
        while(rates.size()>1024) rates.remove(rates.keySet().iterator().next());
        return ++entry[1]<=60;
    }
    @Override public Response apply(Request request) {
        try {
            if(request==null || !"POST".equals(request.httpMethod)) return response(405,"method_not_allowed");
            String source="unknown";
            if(request.requestContext!=null && request.requestContext.get("identity") instanceof Map<?,?> identity)
                source=String.valueOf(identity.get("sourceIp"));
            if(!rate(source)) return response(429,"try_later");
            if(request.body==null || request.body.length()>2800000) return response(413,"request_too_large");
            String contentType=header(request,"Content-Type");
            if(contentType==null || !contentType.toLowerCase(Locale.ROOT).startsWith("application/json"))
                return response(415,"json_required");
            byte[] body=request.isBase64Encoded?Base64.getDecoder().decode(request.body):request.body.getBytes(StandardCharsets.UTF_8);
            if(body.length>2100000) return response(413,"request_too_large");
            JsonNode input=JSON.readTree(body);
            if(input==null || !input.isObject()) return response(400,"invalid_request");
            String action=input.path("action").asText(),token=header(request,"X-FinanceOS-Session");
            Object result=switch(action) {
                case "session" -> service.session(input.path("deviceProof").asText());
                case "snapshot" -> service.snapshot(token,input.path("budgetId").asText());
                case "workspace" -> service.workspace(token,input.path("budgetId").asText(),input.path("operation"));
                case "edit" -> service.edit(token,input.path("budgetId").asText(),input.path("operation"));
                case "write" -> service.write(token,input.path("budgetId").asText(),input.path("operation"));
                case "logout" -> { service.revoke(token); yield Map.of("ok",true); }
                default -> throw new AppService.Failure(404,"route_not_found");
            };
            return new Response(200,headers(),JSON.writeValueAsString(result));
        } catch(AppService.Failure failure) { return response(failure.status,failure.code); }
        catch(com.fasterxml.jackson.core.JacksonException | IllegalArgumentException malformed) { return response(400,"invalid_request"); }
        catch(Exception unavailable) {
            if(unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
            // Never log requests, device proofs, tokens, operation details or throwable messages.
            System.err.println("App API unavailable type="+unavailable.getClass().getSimpleName());
            return response(503,"service_unavailable");
        }
    }
    private static String header(Request request,String key) {
        if(request.headers==null) return null;
        String value=null;
        for(var e:request.headers.entrySet()) if(e.getKey().equalsIgnoreCase(key)) {
            if(value!=null) return null; // ambiguous duplicate casing
            value=e.getValue();
        }
        return value;
    }
    private static Map<String,String> headers() {
        return Map.of("Content-Type","application/json; charset=utf-8","Cache-Control","no-store","Pragma","no-cache");
    }
    private static Response response(int status,String code) {
        return new Response(status,headers(),"{\"error\":\""+code+"\"}");
    }
}
