import unittest,copy
import deploy_app_test as app
class AppDeployTest(unittest.TestCase):
    def meta(self):
        return {"functionId":app.PROCESSOR,"entrypoint":"financeos.cloud.CloudVkProcessor","runtime":"java21","serviceAccountId":app.RUNTIME,
                "environment":{"FINANCEOS_VK_USER_ID":"123","FINANCEOS_VK_CHAT_PEER_ID":"2000000001","FINANCEOS_STATE_KEY":"java-v1/state.json","FINANCEOS_VK_TOKEN":"synthetic-only"},
                "secrets":[{"id":"old","environmentVariable":"OLD"}],"resources":{"memory":"536870912"}}
    def test_isolation_and_preservation(self):
        before=self.meta();api,processor=app.payloads(before,"synthetic-content","0.18.20","synthetic",app.config())
        for k,v in before['environment'].items():self.assertEqual(processor['environment'][k],v)
        self.assertEqual(processor['secrets'][0],before['secrets'][0])
        self.assertNotIn('FINANCEOS_STATE_KEY',api['environment']);self.assertNotIn('FINANCEOS_VK_TOKEN',api['environment'])
        self.assertNotEqual(api['serviceAccountId'],before['serviceAccountId'])
        self.assertEqual(api['environment']['FINANCEOS_APP_BUCKET'],'financeos-app-test-20261203')
    def test_foreign_runtime_rejected(self):
        before=self.meta();before['serviceAccountId']='foreign'
        with self.assertRaises(RuntimeError):app.payloads(before,'x','0.18.20','x',app.config())
    def test_conflicting_app_config_rejected(self):
        before=self.meta();before['environment']['FINANCEOS_APP_BUCKET']='production'
        with self.assertRaises(RuntimeError):app.payloads(before,'x','0.18.20','x',app.config())
if __name__=='__main__':unittest.main()
