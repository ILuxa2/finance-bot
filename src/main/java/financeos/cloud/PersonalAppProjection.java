package financeos.cloud;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import financeos.data.*;
import financeos.vk.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** A separate private read model. Source financial objects are only read. */
public final class PersonalAppProjection {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static boolean stale(JsonNode snapshot,Clock clock){try{return !Instant.parse(snapshot.path("asOf").asText()).atZone(ZoneId.of("Europe/Moscow")).toLocalDate().equals(LocalDate.now(clock.withZone(ZoneId.of("Europe/Moscow"))));}catch(java.time.DateTimeException invalid){return true;}}

    public static ObjectNode render(byte[] backup,byte[] state,long owner,long peer,Set<Long> members,Clock clock) throws Exception {
        Path dir=Files.createTempDirectory("financeos-personal-read-");
        Path base=dir.resolve("base.json"),local=dir.resolve("state.json");
        try {
            Files.write(base,backup);
            var sheets=new LocalSheetBackupReader().read(base); var ids=new TreeSet<String>();
            for(var row:sheets.get("StartupState")) {String id=row.getOrDefault("telegram_user_id","");if(!id.isBlank())ids.add(id);}
            if(ids.size()!=1)throw new IllegalStateException("Expected one budget");
            var data=new LegacyDataMapper().user(sheets,ids.first());
            Files.write(local,state);
            var engine=new LocalBotEngine(owner,Set.of(owner,peer),data,clock,members);
            engine.restoreState(new LocalStateFile(local,owner,data).load().orElseThrow());
            var result=engine.appSnapshot().put("financialVersion",FinanceSnapshots.version(state));
            var receipts=result.withArray("/nativeReceipts");var known=new HashSet<String>();for(var r:receipts)known.add(r.asText());JSON.readTree(state).path("nativeRequests").fieldNames().forEachRemaining(id->{if(known.add("native-"+id))receipts.add("native-"+id);});return result;
        } finally {Files.deleteIfExists(local);Files.deleteIfExists(base);Files.deleteIfExists(dir);}
    }
    public static byte[] edit(byte[] backup,byte[] state,long owner,long peer,Set<Long> members,Clock clock,JsonNode input)throws Exception {
        Path dir=Files.createTempDirectory("financeos-app-edit-");Path base=dir.resolve("base.json"),local=dir.resolve("state.json");
        try {
            Files.write(base,backup);var sheets=new LocalSheetBackupReader().read(base);var ids=new TreeSet<String>();
            for(var row:sheets.get("StartupState")){String id=row.getOrDefault("telegram_user_id","");if(!id.isBlank())ids.add(id);}
            if(ids.size()!=1)throw new IllegalStateException("Expected one budget");
            var data=new LegacyDataMapper().user(sheets,ids.first());Files.write(local,state);
            var file=new LocalStateFile(local,owner,data);var engine=new LocalBotEngine(owner,Set.of(owner,peer),data,clock,members);
            engine.restoreState(file.load().orElseThrow());
            if("append".equals(input.path("action").asText()))engine.appAdd(input.path("requestId").asText(),input.path("kind").asText(),input.path("category").asText(),input.path("section").asText(),input.path("date").asText(),java.math.BigDecimal.valueOf(input.path("kopecks").asLong(),2),input.path("comment").asText());
            else if("transaction".equals(input.path("action").asText()))engine.appTransaction(input.path("commands"));
            else engine.appEdit(input.path("operationId").asText(),input.path("date").asText(),java.math.BigDecimal.valueOf(input.path("kopecks").asLong(),2).toPlainString(),input.path("comment").asText());
            file.save(engine.exportState());var saved=(ObjectNode)JSON.readTree(Files.readAllBytes(local));var original=(ObjectNode)JSON.readTree(state);
            // Preserve each participant's navigation and pending drafts, and all unknown metadata.
            var finance=FinanceSnapshots.project(Files.readAllBytes(local));finance.fields().forEachRemaining(e->original.set(e.getKey(),e.getValue()));
            original.set("undoHistory",saved.path("undoHistory"));
            if(Set.of("append","transaction").contains(input.path("action").asText())){var authors=original.withObject("/operationAuthors");var prior=new HashSet<String>();for(var e:JSON.readTree(state).path("entries"))prior.add(e.path("id").asText());for(var e:saved.path("entries"))if(!prior.contains(e.path("id").asText()))authors.put(e.path("id").asText(),input.path("actor").asLong());}
            return JSON.writeValueAsBytes(original);
        } finally {Files.deleteIfExists(local);Files.deleteIfExists(base);Files.deleteIfExists(dir);}
    }

    public static void publish(ObjectStorageStateStore source,ObjectStorageStateStore base,
                               ObjectStorageStateStore target,long owner,long peer,Set<Long> members) throws Exception {
        for(int n=0;n<3;n++) {
            // Read target first: a concurrent publisher forces a fresh source read after CAS loss.
            var old=target.load(); var current=source.load().orElseThrow(); var backup=base.load().orElseThrow();
            var envelope=JSON.readTree(current.bytes());
            var state=Base64.getDecoder().decode(envelope.path("stateBase64").asText());
            var snapshot=render(backup.bytes(),state,owner,peer,members,Clock.system(ZoneId.of("Europe/Moscow")));
            snapshot.put("revision",old.isEmpty()?1:Math.addExact(JSON.readTree(old.get().bytes()).path("revision").asLong(),1));
            snapshot.put("sourceStateEtag",current.etag());
            if(!source.load().orElseThrow().etag().equals(current.etag()) || !base.load().orElseThrow().etag().equals(backup.etag()))continue;
            // Never disclose original state, undo snapshots, grants or VK details to the client.
            snapshot.remove("sourceStateEtag");
            byte[] bytes=JSON.writeValueAsBytes(snapshot);
            if(bytes.length>4*1024*1024)throw new IllegalStateException("Personal read model too large");
            if(target.save(old.map(ObjectStorageStateStore.Snapshot::etag).orElse(null),bytes))return;
        }
        throw new IllegalStateException("Personal read model publication deferred");
    }
}
