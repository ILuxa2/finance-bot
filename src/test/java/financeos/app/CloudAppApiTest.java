package financeos.app;

import java.util.*;
import java.time.*;
import java.nio.charset.StandardCharsets;

public final class CloudAppApiTest {
    static CloudAppApi.Request request(String body) {
        var r=new CloudAppApi.Request();r.httpMethod="POST";r.body=body;
        r.headers=Map.of("content-type","application/json");return r;
    }
    static void status(CloudAppApi.Response response,int expected){if(response.statusCode()!=expected)throw new AssertionError(response);}
    public static void main(String[] args)throws Exception {
        var db=new AppServiceTest.Memory();var service=new AppService(db,new byte[32],Clock.systemUTC(),Set.of(123L),2000000001L);
        var api=new CloudAppApi(service);
        status(api.apply(null),405);status(api.apply(request("[]")),400);
        status(api.apply(request("{")),400);status(api.apply(request(" ".repeat(2800001))),413);
        var noType=request("{}");noType.headers=Map.of();status(api.apply(noType),415);
        status(api.apply(request("{\"action\":\"confirm\",\"actor\":123}")),404);
        status(api.apply(request("{\"action\":\"snapshot\",\"budgetId\":\"production\"}")),403);
        status(api.apply(request("{\"action\":\"snapshot\",\"budgetId\":\"qa-shared\"}")),401);
        var encoded=request(Base64.getEncoder().encodeToString("{\"action\":\"session\"}".getBytes(StandardCharsets.UTF_8)));encoded.isBase64Encoded=true;
        status(api.apply(encoded),400);
        for(int n=0;n<65;n++)api.apply(request("{}"));status(api.apply(request("{}")),429);
        if(!db.objects.isEmpty())throw new AssertionError("Anonymous requests wrote storage");
        if(!"no-store".equals(api.apply(null).headers().get("Cache-Control")))throw new AssertionError();
        System.out.println("CloudAppApiTest passed: protocol, no anonymous writes, limits, no-store");
    }
}
