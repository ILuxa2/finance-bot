package financeos.app;

import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

public final class AppServiceTest {
    static final class Memory implements AppStore {
        final Map<String,Value> objects=new HashMap<>(); int counter;
        public synchronized Optional<Value> load(String key) { return Optional.ofNullable(objects.get(key)); }
        public synchronized boolean save(String key,String revision,byte[] bytes) {
            var old=objects.get(key);
            if(!Objects.equals(old==null?null:old.revision(),revision)) return false;
            objects.put(key,new Value(bytes,""+(++counter))); return true;
        }
    }
    static final class Time extends Clock {
        Instant at=Instant.parse("2026-12-03T19:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return Clock.fixed(at,zone);}
        public Instant instant(){return at;}
    }
    interface Action { void run() throws Exception; }
    static void denied(int status,Action action) throws Exception {
        try {action.run();throw new AssertionError("Expected failure "+status);}
        catch(AppService.Failure expected){if(expected.status!=status)throw new AssertionError(expected.status+" "+expected.code);}
    }
    static void check(boolean yes){if(!yes)throw new AssertionError();}
    public static void main(String[] args) throws Exception {
        var db=new Memory();var time=new Time();byte[] key=new byte[32];new SecureRandom().nextBytes(key);
        var service=new AppService(db,key,time,Set.of(123L,456L),2000000001L);
        byte[] raw=new byte[32];new SecureRandom().nextBytes(raw);
        String proof=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        String code=time.instant().getEpochSecond()+"."+hash;
        denied(401,()->service.session(proof));check(db.objects.isEmpty());
        denied(403,()->service.confirm(code,789,2000000001L));
        denied(403,()->service.confirm(code,123,2000000002L));
        denied(410,()->service.confirm((time.instant().getEpochSecond()-601)+"."+hash,123,2000000001L));
        service.confirm(code,123,2000000001L);
        int records=db.objects.size();service.confirm(code,123,2000000001L);check(db.objects.size()==records);
        denied(409,()->service.confirm(code,456,2000000001L));
        var session=service.session(proof);String token=session.path("accessToken").asText();
        denied(403,()->service.snapshot(token,"production"));
        denied(401,()->service.snapshot(token+"a",AppService.BUDGET));
        var initial=service.snapshot(token,AppService.BUDGET);
        check(initial.path("balance").asLong()==10000000 && initial.path("revision").asLong()==1);
        var mapper=new ObjectMapper();var write=mapper.createObjectNode().put("requestId","test-request-00001")
                .put("expectedRevision",1).put("kind","expense").put("kopecks",12550)
                .put("section","Питание").put("category","Кофе").put("comment","synthetic")
                .put("date","2026-12-03");
        var saved=service.write(token,AppService.BUDGET,write);
        check(saved.path("balance").asLong()==9987450 && saved.path("revision").asLong()==2);
        check(saved.path("sections").get(1).path("spent").asLong()==12550);
        check(service.write(token,AppService.BUDGET,write).path("operations").size()==1);
        var different=write.deepCopy().put("kopecks",1);
        denied(409,()->service.write(token,AppService.BUDGET,different));
        var stale=write.deepCopy().put("requestId","test-request-00002");
        denied(409,()->service.write(token,AppService.BUDGET,stale));
        var invalid=write.deepCopy().put("requestId","test-request-00003").put("expectedRevision",2).put("kopecks",-1);
        denied(400,()->service.write(token,AppService.BUDGET,invalid));
        var income=write.deepCopy().put("requestId","test-request-00004").put("expectedRevision",2)
                .put("kind","income").put("section","Доходы").put("kopecks",50000);
        service.writeFromVk(456,2000000001L,income);
        check(service.snapshot(token,AppService.BUDGET).path("balance").asLong()==10037450);
        denied(403,()->service.writeFromVk(789,2000000001L,income));
        // Same mutation raced from two devices: one financial commit, one idempotent reply.
        var race=write.deepCopy().put("requestId","test-request-00005").put("expectedRevision",3);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->service.write(token,AppService.BUDGET,race));
            var b=pool.submit(()->service.write(token,AppService.BUDGET,race));a.get();b.get();
        }
        check(service.snapshot(token,AppService.BUDGET).path("operations").size()==3);
        time.at=time.at.plusSeconds(901);
        denied(401,()->service.snapshot(token,AppService.BUDGET));
        String renewed=service.session(proof).path("accessToken").asText();
        service.revoke(renewed);
        denied(401,()->service.session(proof));
        denied(401,()->service.snapshot(renewed,AppService.BUDGET));
        check(db.objects.keySet().stream().allMatch(k->k.startsWith("grants/")||k.equals("test-budgets/qa-shared.json")));
        check(db.objects.values().stream().noneMatch(v->new String(v.bytes()).contains(proof)));
        System.out.println("AppServiceTest passed: pairing, isolation, expiry/revocation, money, conflicts, idempotency, races");
    }
}
