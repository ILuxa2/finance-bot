package financeos.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

/** Scoped device grants: QA writes and a separate read-only personal projection. */
public final class AppService {
    public static final String BUDGET = "qa-shared";
    public static final String MAIN = "main-shared";
    public interface PersonalReader { ObjectNode read() throws Exception; }
    private PersonalReader personalReader;
    public interface PersonalEditor { ObjectNode edit(long actor,JsonNode input) throws Exception; }
    private PersonalEditor personalEditor;
    public AppService editable(PersonalEditor editor){this.personalEditor=Objects.requireNonNull(editor);return this;}
    public AppService personal(PersonalReader reader) { this.personalReader=Objects.requireNonNull(reader); return this; }
    private boolean known(String budget) { return BUDGET.equals(budget) || (MAIN.equals(budget) && personalReader!=null); }
    private static final String BUDGET_KEY = "test-budgets/qa-shared.json";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private final AppStore store;
    private final byte[] signingKey;
    private final Clock clock;
    private final Set<Long> members;
    private final long peer;
    public static final class Failure extends Exception {
        public final int status;
        public final String code;
        public Failure(int status, String code) { super(code); this.status=status; this.code=code; }
    }
    public AppService(AppStore store, byte[] signingKey, Clock clock, Set<Long> members, long peer) {
        if (signingKey.length != 32 || members.isEmpty() || peer < 2_000_000_000L)
            throw new IllegalArgumentException("Invalid app configuration");
        this.store=store; this.signingKey=signingKey.clone(); this.clock=clock;
        this.members=Set.copyOf(members); this.peer=peer;
    }
    private long now() { return clock.instant().getEpochSecond(); }
    private static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static String grantKey(String hash) { return "grants/"+hash+".json"; }
    private static ObjectNode object(byte[] bytes) throws Exception {
        if (bytes.length > 4*1024*1024) throw new Failure(503,"stored_data_too_large");
        var node=JSON.readTree(bytes);
        if (!node.isObject()) throw new Failure(503,"stored_data_invalid");
        return (ObjectNode)node;
    }
    private static void require(boolean valid, int status, String code) throws Failure {
        if(!valid) throw new Failure(status,code);
    }
    /** Invoked only after authenticated VK identity + chat membership validation. */
    public void confirm(String code, long actor, long chat) throws Exception { confirm(code,actor,chat,BUDGET); }
    public void confirm(String code, long actor, long chat,String budget) throws Exception {confirm(code,actor,chat,budget,false);}
    public void confirm(String code,long actor,long chat,String budget,boolean editing) throws Exception {confirm(code,actor,chat,budget,editing,false);}
    public void confirm(String code,long actor,long chat,String budget,boolean editing,boolean managing) throws Exception {
        require(!managing || editing,403,"management_unavailable");
        require(!editing || (MAIN.equals(budget) && personalEditor!=null),403,"editing_unavailable");
        require(known(budget),403,"budget_forbidden");
        require(members.contains(actor) && chat==peer,403,"member_required");
        require(code!=null && code.matches("[0-9]{10}\\.[0-9a-f]{64}"),400,"invalid_link_code");
        long issued=Long.parseLong(code.substring(0,10));
        require(issued<=now()+30 && issued>=now()-600,410,"link_expired");
        String id=code.substring(11), key=grantKey(id);
        for(int attempt=0;attempt<6;attempt++) {
            var old=store.load(key);
            if(old.isPresent()) {
                var existing=object(old.get().bytes());
                require(existing.path("actor").asLong()==actor && existing.path("issued").asLong()==issued
                        && managing==existing.path("canManage").asBoolean() && editing==existing.path("canEdit").asBoolean() && budget.equals(existing.path("budgetId").asText()) && !existing.path("revoked").asBoolean() && existing.path("expires").asLong()>now(),
                        409,"link_already_used");
                return; // callback retries never extend the grant lifetime
            }
            var grant=JSON.createObjectNode().put("actor",actor).put("issued",issued)
                    .put("expires",now()+7*86400).put("budgetId",budget).put("canEdit",editing).put("canManage",managing).put("revoked",false);
            if(store.save(key,null,JSON.writeValueAsBytes(grant))) return;
        }
        throw new Failure(409,"concurrent_change");
    }
    /** The proof is 256 random bits generated on the device; VK sees only its hash. */
    public ObjectNode session(String proof) throws Exception {
        require(proof!=null && proof.matches("[A-Za-z0-9_-]{43}"),400,"invalid_device_proof");
        byte[] raw=Base64.getUrlDecoder().decode(proof);
        require(raw.length==32 && B64.encodeToString(raw).equals(proof),400,"invalid_device_proof");
        String id=hash(raw);
        var grant=readGrant(id); String budget=grant.path("budgetId").asText();
        long expires=now()+900;
        var payload=JSON.createObjectNode().put("grant",id).put("actor",grant.path("actor").asLong())
                .put("budgetId",budget).put("canEdit",grant.path("canEdit").asBoolean()).put("canManage",grant.path("canManage").asBoolean()).put("issued",now()).put("expires",expires);
        String encoded=B64.encodeToString(JSON.writeValueAsBytes(payload));
        return JSON.createObjectNode().put("accessToken",encoded+"."+signature(encoded))
                .put("accountId","vk-"+grant.path("actor").asLong()).put("budgetId",budget).put("readOnly",MAIN.equals(budget) && !grant.path("canEdit").asBoolean()).put("canEdit",grant.path("canEdit").asBoolean()).put("canManage",grant.path("canManage").asBoolean())
                .put("expiresAt",Instant.ofEpochSecond(expires).toString())
                .put("deviceExpiresAt",Instant.ofEpochSecond(grant.path("expires").asLong()).toString());
    }
    private ObjectNode readGrant(String id) throws Exception {
        require(id.matches("[0-9a-f]{64}"),401,"session_invalid");
        var value=store.load(grantKey(id));
        require(value.isPresent(),401,"confirmation_required");
        var grant=object(value.get().bytes());
        require(!grant.path("revoked").asBoolean() && grant.path("expires").asLong()>now()
                && known(grant.path("budgetId").asText())
                && members.contains(grant.path("actor").asLong()),401,"device_expired");
        return grant;
    }
    private String signature(String encoded) throws Exception {
        var mac=Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(signingKey,"HmacSHA256"));
        return B64.encodeToString(mac.doFinal(("financeos-app-v1."+encoded).getBytes(StandardCharsets.US_ASCII)));
    }
    private ObjectNode authorize(String token,String budget) throws Exception {
        require(budget==null || known(budget),403,"budget_forbidden");
        require(token!=null && token.length()<1024 && token.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]{43}"),401,"session_invalid");
        String[] parts=token.split("\\.");
        require(MessageDigest.isEqual(signature(parts[0]).getBytes(StandardCharsets.US_ASCII),
                parts[1].getBytes(StandardCharsets.US_ASCII)),401,"session_invalid");
        var claims=object(Base64.getUrlDecoder().decode(parts[0]));
        long issued=claims.path("issued").asLong(), expires=claims.path("expires").asLong();
        require(issued<=now()+30 && expires>now() && expires-issued==900 && expires<=now()+930
                && known(claims.path("budgetId").asText()),401,"session_expired");
        require(budget==null || budget.equals(claims.path("budgetId").asText()),403,"budget_forbidden");
        var grant=readGrant(claims.path("grant").asText());
        require(claims.path("actor").asLong()==grant.path("actor").asLong() && claims.path("canManage").asBoolean()==grant.path("canManage").asBoolean() && claims.path("canEdit").asBoolean()==grant.path("canEdit").asBoolean() && claims.path("budgetId").asText().equals(grant.path("budgetId").asText()),401,"session_invalid");
        return claims;
    }
    public void revoke(String token) throws Exception {
        var claims=authorize(token,null); String key=grantKey(claims.path("grant").asText());
        for(int n=0;n<6;n++) {
            var value=store.load(key).orElseThrow(); var grant=object(value.bytes());
            grant.put("revoked",true);
            if(store.save(key,value.revision(),JSON.writeValueAsBytes(grant))) return;
        }
        throw new Failure(409,"concurrent_change");
    }
    public ObjectNode snapshot(String token,String budget) throws Exception {
        authorize(token,budget); return MAIN.equals(budget)?personalReader.read():project(budget());
    }
    private ObjectNode budget() throws Exception {
        for(int n=0;n<6;n++) {
            var value=store.load(BUDGET_KEY);
            if(value.isPresent()) return object(value.get().bytes());
            var initial=JSON.createObjectNode().put("revision",1).put("openingBalance",10000000);
            initial.putArray("operations"); initial.putObject("requests");
            var sections=initial.putArray("sections");
            sections.addObject().put("name","Машина").put("planned",2000000);
            sections.addObject().put("name","Питание").put("planned",1500000);
            sections.addObject().put("name","Жильё").put("planned",3500000);
            if(store.save(BUDGET_KEY,null,JSON.writeValueAsBytes(initial))) return initial;
        }
        throw new Failure(409,"concurrent_change");
    }
    private ObjectNode project(ObjectNode state) throws Exception {
        var result=JSON.createObjectNode().put("schema",1).put("budgetId",BUDGET)
                .put("revision",state.path("revision").asLong()).put("asOf",clock.instant().toString()).put("financialVersion",hash(JSON.writeValueAsBytes(state)));
        long balance=state.path("openingBalance").asLong();
        var spent=new HashMap<String,Long>(); var operations=result.putArray("operations");
        var month=YearMonth.now(clock.withZone(ZoneId.of("Europe/Moscow")));
        for(var op:state.path("operations")) {
            long amount=op.path("kopecks").asLong(); boolean income=op.path("income").asBoolean();
            balance=Math.addExact(balance,income?amount:-amount);
            if(!income && YearMonth.from(LocalDate.parse(op.path("date").asText())).equals(month))
                spent.merge(op.path("section").asText(),amount,Math::addExact);
            operations.add(op.deepCopy());
        }
        result.put("balance",balance); var sections=result.putArray("sections");
        for(var section:state.path("sections")) {
            var copy=section.deepCopy(); ((ObjectNode)copy).put("spent",spent.getOrDefault(section.path("name").asText(),0L));
            sections.add(copy);
        }
        return result;
    }
    public ObjectNode workspace(String token,String budget,JsonNode input)throws Exception {
        var claims=authorize(token,budget);
        require(MAIN.equals(budget) && claims.path("canManage").asBoolean() && personalEditor!=null,403,"management_not_approved");
        var command=WorkspaceCommand.validate(input,clock);command.put("device",claims.path("grant").asText());
        return personalEditor.edit(claims.path("actor").asLong(),command);
    }

    public ObjectNode edit(String token,String budget,JsonNode input)throws Exception {
        if(Set.of("append","transaction").contains(input.path("action").asText())){var claims=authorize(token,budget);require(MAIN.equals(budget)&&claims.path("canManage").asBoolean()&&personalEditor!=null,403,"management_not_approved");return personalEditor.edit(claims.path("actor").asLong(),EditCommand.validate(input,clock));}
        var claims=authorize(token,budget);require(!"workspace".equals(input.path("action").asText()),403,"management_not_approved");var clean=EditCommand.validate(input,clock);
        if(MAIN.equals(budget)) {
            require(claims.path("canEdit").asBoolean() && personalEditor!=null,403,"editing_not_approved");
            return personalEditor.edit(claims.path("actor").asLong(),clean);
        }
        for(int n=0;n<6;n++) {
            var value=store.load(BUDGET_KEY).orElseThrow();var state=object(value.bytes());
            var requests=(ObjectNode)state.path("requests");String id="edit:"+clean.path("requestId").asText();
            String digest=hash(JSON.writeValueAsBytes(clean));
            if(requests.has(id)) {require(requests.path(id).asText().equals(digest),409,"request_id_reused");return project(state);}
            require(clean.path("expectedVersion").asText().equals(hash(JSON.writeValueAsBytes(state))),409,"revision_conflict");
            ObjectNode selected=null;for(var op:state.path("operations"))if(op.path("id").asText().equals(clean.path("operationId").asText()))selected=(ObjectNode)op;
            require(selected!=null,400,"operation_not_found");
            selected.put("date",clean.path("date").asText()).put("kopecks",clean.path("kopecks").asLong()).put("comment",clean.path("comment").asText());
            state.put("revision",Math.addExact(state.path("revision").asLong(),1));requests.put(id,digest);
            if(store.save(BUDGET_KEY,value.revision(),JSON.writeValueAsBytes(state)))return project(state);
        }
        throw new Failure(409,"concurrent_change");
    }

    public ObjectNode write(String token,String budget,JsonNode input) throws Exception {
        authorize(token,budget); require(BUDGET.equals(budget),403,"read_only_budget"); return writeChecked(input);
    }
    /** Explicit QA-only VK operation, authenticated by the existing processor. */
    public ObjectNode writeFromVk(long actor,long chat,JsonNode input) throws Exception {
        require(members.contains(actor) && chat==peer,403,"member_required");
        return writeChecked(input);
    }
    public long testRevision(long actor,long chat) throws Exception {
        require(members.contains(actor) && chat==peer,403,"member_required");
        return budget().path("revision").asLong();
    }
    private ObjectNode writeChecked(JsonNode input) throws Exception {
        require(input.isObject(),400,"invalid_operation");
        String key=input.path("requestId").asText(),kind=input.path("kind").asText();
        String category=input.path("category").asText().strip(),section=input.path("section").asText();
        String comment=input.path("comment").asText().strip(),date=input.path("date").asText();
        require(key.matches("[A-Za-z0-9_-]{16,80}") && Set.of("expense","income").contains(kind)
                && input.path("kopecks").isIntegralNumber() && input.path("kopecks").canConvertToLong()
                && input.path("expectedRevision").isIntegralNumber(),400,"invalid_operation");
        long amount=input.path("kopecks").asLong(),expected=input.path("expectedRevision").asLong();
        require(amount>0 && amount<=1_000_000_000L && !category.isEmpty() && category.length()<=80
                && !category.chars().anyMatch(Character::isISOControl) && comment.length()<=500
                && !comment.chars().anyMatch(Character::isISOControl),400,"invalid_operation");
        LocalDate day;
        try { day=LocalDate.parse(date); } catch(RuntimeException e) { throw new Failure(400,"invalid_date"); }
        require(day.getYear()>=2000 && day.getYear()<=2100,400,"invalid_date");
        var normalized=JSON.createObjectNode().put("kind",kind).put("category",category).put("section",section)
                .put("comment",comment).put("date",date).put("kopecks",amount);
        String digest=hash(JSON.writeValueAsBytes(normalized));
        budget();
        for(int attempt=0;attempt<6;attempt++) {
            var value=store.load(BUDGET_KEY).orElseThrow(); var state=object(value.bytes());
            var requests=(ObjectNode)state.path("requests");
            if(requests.has(key)) {
                require(digest.equals(requests.path(key).asText()),409,"request_id_reused");
                return project(state);
            }
            require(state.path("revision").asLong()==expected,409,"revision_conflict");
            require(state.path("operations").size()<2000,409,"test_budget_full");
            boolean sectionExists=false;
            for(var s:state.path("sections")) if(s.path("name").asText().equals(section)) sectionExists=true;
            require(kind.equals("income")?section.equals("Доходы"):sectionExists,400,"section_invalid");
            var op=normalized.deepCopy(); op.remove("kind"); op.put("income",kind.equals("income")).put("id",key);
            ((ArrayNode)state.path("operations")).insert(0,op); requests.put(key,digest);
            state.put("revision",Math.addExact(expected,1));
            if(store.save(BUDGET_KEY,value.revision(),JSON.writeValueAsBytes(state))) return project(state);
        }
        throw new Failure(409,"concurrent_change");
    }
}
