"""Manual main-only OIDC deployment: isolated app API, then opt-in VK bridge.
Does not read financial objects or Lockbox payloads. Existing ingress/reminders untouched.
"""
import argparse,base64,copy,hashlib,json,os,re
from pathlib import Path
import deploy
ROOT=Path(__file__).resolve().parents[1]
PROCESSOR="d4ep8ea2jl4ldogoilcm"
RUNTIME="ajefkoc36mb0t28c0i5m"

def config():
    value=json.loads((ROOT/"cloud/app-test.json").read_text())
    expected={"functionId":"d4e59d0ruti4smelqpps","runtimeServiceAccountId":"aje55up4lgnlt0fj7ufg",
              "bucket":"financeos-app-test-20261203","secretId":"e6q5jpbb468nb11de09t","secretVersionId":"e6qqq40koaji86ussjl6"}
    if value!=expected:raise RuntimeError("Unexpected isolated app resource configuration")
    return value

def payloads(meta,content,version,commit,cfg):
    if meta.get("functionId")!=PROCESSOR or meta.get("entrypoint")!="financeos.cloud.CloudVkProcessor" or meta.get("serviceAccountId")!=RUNTIME or meta.get("runtime")!="java21":
        raise RuntimeError("Unexpected processor configuration")
    environment=copy.deepcopy(meta.get("environment",{}))
    required=("FINANCEOS_VK_USER_ID","FINANCEOS_VK_CHAT_PEER_ID")
    if any(not re.fullmatch(r"[0-9]+",environment.get(k,"")) for k in required):raise RuntimeError("Invalid VK identity configuration")
    if not re.fullmatch(r"[0-9,]*",environment.get("FINANCEOS_VK_MEMBER_IDS","")):raise RuntimeError("Invalid member list")
    app_env={"FINANCEOS_APP_MODE":"test","FINANCEOS_APP_BUCKET":cfg["bucket"],"FINANCEOS_APP_PERSONAL_BUCKET":"financeos-app-read-20261203","FINANCEOS_APP_EDIT_ENABLED":"true"}
    for k,v in app_env.items():
        if k in environment and environment[k]!=v:raise RuntimeError("Conflicting app configuration")
    environment.update(app_env)
    secret={"id":cfg["secretId"],"versionId":cfg["secretVersionId"],"key":"session-signing-key","environmentVariable":"FINANCEOS_APP_SIGNING_KEY"}
    secrets=copy.deepcopy(meta.get("secrets",[]))
    old=[s for s in secrets if s.get("environmentVariable")=="FINANCEOS_APP_SIGNING_KEY"]
    if old and old!=[secret]:raise RuntimeError("Conflicting signing secret")
    if not old:secrets.append(secret)
    processor={k:copy.deepcopy(v) for k,v in meta.items() if k in deploy.FIELDS}
    processor.update(functionId=PROCESSOR,environment=environment,secrets=secrets,content=content,
                     description=f"FinanceOS v{version}; isolated app bridge; git {commit}")
    api_environment={k:environment[k] for k in required}
    if "FINANCEOS_VK_MEMBER_IDS" in environment:api_environment["FINANCEOS_VK_MEMBER_IDS"]=environment["FINANCEOS_VK_MEMBER_IDS"]
    api_environment.update(app_env)
    api={"functionId":cfg["functionId"],"runtime":"java21","entrypoint":"financeos.app.CloudAppApi",
         "resources":{"memory":"536870912"},"executionTimeout":"30s","concurrency":"1",
         "serviceAccountId":cfg["runtimeServiceAccountId"],"environment":api_environment,"secrets":[secret],
         "content":content,"description":f"FinanceOS app test API v{version}; git {commit}"}
    return api,processor

def versions(token,function):
    data=deploy.request(deploy.API+"/versions?functionId="+function+"&pageSize=100",token)
    latest=[v for v in data.get("versions",[]) if "$latest" in v.get("tags",[])]
    if len(latest)>1:raise RuntimeError("Ambiguous app version")
    return latest[0] if latest else None

def main():
    parser=argparse.ArgumentParser();parser.add_argument("--version",required=True);parser.add_argument("--apply",action="store_true");args=parser.parse_args()
    if os.environ.get("GITHUB_REPOSITORY")!="ILuxa2/finance-bot" or os.environ.get("GITHUB_REF")!="refs/heads/main" or os.environ.get("GITHUB_EVENT_NAME")!="workflow_dispatch":
        raise RuntimeError("App deployment is manual and main-only")
    build=json.loads((ROOT/"target/ci/build.json").read_text());commit=os.environ["GITHUB_SHA"]
    if build["version"]!=args.version or build["commit"]!=commit:raise RuntimeError("Version/commit mismatch")
    archive=ROOT/"target/ci"/build["artifact"]
    if hashlib.sha256(archive.read_bytes()).hexdigest()!=build["sha256"]:raise RuntimeError("Artifact checksum mismatch")
    cfg=config();token=deploy.identity();before=deploy.latest(token,PROCESSOR);app_before=versions(token,cfg["functionId"])
    api,processor=payloads(before,base64.b64encode(archive.read_bytes()).decode(),args.version,commit,cfg)
    if not args.apply:print("App test dry run passed; no versions created");return
    for label,body,old in [("app-test-api",api,app_before),("processor",processor,before)]:
        current=versions(token,body["functionId"])
        if (current or {}).get("id")!=(old or {}).get("id"):raise RuntimeError("Concurrent deployment; inspect before retry")
        new=deploy.wait(token,deploy.request(deploy.API+"/versions",token,body))
        active=deploy.latest(token,body["functionId"])
        if active.get("id")!=new or active.get("status")!="ACTIVE":raise RuntimeError("New version not active")
        for field in deploy.FIELDS:
            if field in body and not deploy.config_equal(field,body[field],active.get(field)):raise RuntimeError("Unexpected deployed field: "+field)
        print(label,"active",new,"previous",(old or {}).get("id","none"),flush=True)
        with open(os.environ["GITHUB_STEP_SUMMARY"],"a",encoding="utf-8") as f:f.write(f"- {label}: `{new}`, previous `{(old or {}).get('id','none')}`\n")
if __name__=="__main__":main()
