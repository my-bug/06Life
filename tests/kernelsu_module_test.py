#!/usr/bin/env python3
import importlib.util,json,os,pathlib,subprocess,tempfile,unittest,zipfile,hashlib
ROOT=pathlib.Path(__file__).resolve().parents[1]
CORE=ROOT/'src/kernelsu/lan_guard/core.sh'

class PolicyTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory(prefix='06life-ksu-')
        self.dir=pathlib.Path(self.tmp.name)
        self.state=self.dir/'state';(self.state/'owned').mkdir(parents=True)
        self.db=self.dir/'fake.json'
        self.tool=self.dir/'tool'
        self.tool.write_text('#!/bin/sh\nexec '+os.sys.executable+' '+str(ROOT/'tests/kernelsu/fake_tools.py')+' "$@"\n');self.tool.chmod(0o755)
        self.write({'packages':{'com.baidu.carlife.xiaomi':10270,'com.miui.carlink':10164,'org.example.other':10280},'rules':{},'writes':[],'generation':0})
    def tearDown(self):self.tmp.cleanup()
    def read(self):return json.loads(self.db.read_text())
    def write(self,data):self.db.write_text(json.dumps(data))
    def run_policy(self,commands='reconcile',ok=True):
        code=f'. "{CORE}"\nSTATE="{self.state}"\nBPF="{self.tool}"\nCMD="{self.tool}"\nBOOT_ID=boot-A\n'+commands
        r=subprocess.run(['/bin/sh','-c',code],text=True,errors='replace',capture_output=True,env={**os.environ,'SIXLIFE_TEST_STATE':str(self.db)})
        if ok:self.assertEqual(r.returncode,0,r.stdout+r.stderr)
        return r
    def test_only_targets_and_cache_invalidation(self):
        self.run_policy();d=self.read();self.assertEqual(d['rules'],{'10164':1,'10270':1});self.assertEqual(d['generation'],2)
        self.run_policy();self.assertEqual(self.read()['writes'],d['writes']);self.assertEqual(self.read()['generation'],2)
    def test_system_reset_is_repaired(self):
        self.run_policy();d=self.read();del d['rules']['10270'];self.write(d)
        self.run_policy();self.assertEqual(self.read()['rules']['10270'],1)
    def test_cleanup_preserves_external_rule(self):
        d=self.read();d['rules']={'10270':1,'10280':1};self.write(d)
        self.run_policy();self.run_policy('cleanup_rules');self.assertEqual(self.read()['rules'],{'10270':1,'10280':1})
    def test_existing_deny_is_preserved(self):
        d=self.read();d['rules']['10270']=0;self.write(d)
        self.assertNotEqual(self.run_policy(ok=False).returncode,0);self.assertEqual(self.read()['rules']['10270'],0)
    def test_uid_change_removes_old_rule(self):
        self.run_policy();d=self.read();d['packages']['com.baidu.carlife.xiaomi']=10301;self.write(d)
        self.run_policy();self.assertEqual(self.read()['rules'],{'10164':1,'10301':1})
    def test_shared_uid_is_not_granted(self):
        self.run_policy();d=self.read();d['packages']['org.example.shared']=10270;self.write(d)
        self.run_policy();self.assertEqual(self.read()['rules'],{'10164':1})
    def test_package_outage_does_not_revoke(self):
        self.run_policy();d=self.read();d['package_unavailable']=True;self.write(d)
        self.assertNotEqual(self.run_policy(ok=False).returncode,0);self.assertEqual(self.read()['rules'],d['rules'])
    def test_incompatible_map_does_not_write(self):
        d=self.read();d['map_type']='hash';self.write(d)
        self.assertNotEqual(self.run_policy(ok=False).returncode,0);self.assertEqual(self.read()['writes'],[])
    def test_map_replacement_does_not_claim_external_rules(self):
        self.run_policy();d=self.read();d['map_id']=80;d['rules']={'10270':1};self.write(d)
        self.run_policy();self.run_policy('cleanup_rules');self.assertEqual(self.read()['rules'],{'10270':1})
    def test_external_deny_after_ownership_is_not_deleted(self):
        self.run_policy();d=self.read();d['rules']['10270']=0;self.write(d)
        self.run_policy('cleanup_rules');self.assertEqual(self.read()['rules'],{'10270':0})
    def test_uninstall_and_absent_apps(self):
        self.run_policy();d=self.read();d['packages']={};self.write(d)
        self.run_policy();self.assertEqual(self.read()['rules'],{})
    def test_cleanup_after_process_restart(self):
        self.run_policy();self.run_policy('cleanup_rules');self.assertEqual(self.read()['rules'],{})
    def test_boot_id_prevents_claiming_new_boot_external_rules(self):
        self.run_policy()
        self.run_policy('BOOT_ID=boot-B\nreconcile\ncleanup_rules')
        self.assertEqual(self.read()['rules'],{'10270':1,'10164':1})
    def test_key_encoding(self):
        r=self.run_policy('uid_key 10270');b=bytes.fromhex(r.stdout)
        self.assertEqual(b,bytes.fromhex('200000001e280000')+bytes(20))

class PackagingTests(unittest.TestCase):
    def test_syntax(self):
        for p in (ROOT/'src/kernelsu/lan_guard').glob('*.sh'):
            subprocess.run(['/bin/sh','-n',str(p)],check=True)
    def test_reproducible_module(self):
        spec=importlib.util.spec_from_file_location('build_lan',ROOT/'scripts/build_lan_module.py');m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
        path=m.build();first=path.read_bytes();m.build();self.assertEqual(path.read_bytes(),first)
        with zipfile.ZipFile(path) as z:
            self.assertTrue({'module.prop','config.sh','service.sh','uninstall.sh','guard.sh','core.sh','skip_mount'}<=set(z.namelist()))
            self.assertFalse(any(n.startswith(('system/','preinit/')) for n in z.namelist()))
            self.assertIn('sixlife_lan_guard',z.read('module.prop').decode())

if __name__=='__main__':unittest.main(verbosity=2)
