"""Promotion transaction tests use temporary fixtures only, never repository data."""
from pathlib import Path
from tempfile import TemporaryDirectory
import json
import unittest
from unittest.mock import patch
from hashlib import sha256
import menu_link_promotion as p

class PromotionTests(unittest.TestCase):
    def setUp(self):
        self.temp=TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name);self.stage=self.root/'stage';self.stage.mkdir();(self.root/'data').mkdir()
        self.changes={'menu_assets.txt':b'new menu\n','restaurants.txt':b'new roster\n'}
        for name in self.changes:(self.root/'data'/name).write_bytes(b'old '+name.encode())
        (self.root/'data/protected.txt').write_bytes(b'untouched')
        before=p.snapshot(self.root);after={**before,**{'data/'+n:sha256(v).hexdigest() for n,v in self.changes.items()}}
        self.body=dict(before=before,after=after,approvalSha256='owner-hash',toolSha256=p.digest(Path(p.__file__)),targets=p.TARGETS,head='test-head',counts={})
        self.token=sha256(p.canonical(self.body)).hexdigest()[:12]
        self.plan=dict(state='READY',body=self.body,promotionToken=self.token)
        self.save_plan()
        self.addCleanup(patch.stopall)
        patch.object(p,'build',return_value=(self.body,self.changes)).start()
        self.branch_patch=patch.object(p,'branch_guard');self.branch_patch.start();patch.object(p,'git',return_value='test-head').start()
        self.java=patch.object(p,'check_java').start()

    def save_plan(self):p.write_json(self.stage/'MENU_LINK_PROMOTION_PLAN.json',self.plan)
    def apply(self,token=None):p.apply(self.root,self.stage,token or self.token,'fixture owner')
    def test_apply_backs_up_both_and_preserves_other_hashes(self):
        self.apply();self.assertEqual(p.snapshot(self.root),self.body['after'])
        for target in p.TARGETS:self.assertEqual(p.digest(self.stage/'menu_link_backup'/Path(target).name),self.body['before'][target])
        self.assertEqual(json.loads((self.stage/'MENU_LINK_APPLY_RECEIPT.json').read_bytes())['state'],'APPLIED')
    def test_rollback_restores_all_hashes(self):
        self.apply();p.rollback(self.root,self.stage,self.token);self.assertEqual(p.snapshot(self.root),self.body['before'])
    def test_postcheck_failure_automatically_restores_backups(self):
        self.java.side_effect=[None,ValueError('synthetic postcheck failure')]
        with self.assertRaises(ValueError):self.apply()
        self.assertEqual(p.snapshot(self.root),self.body['before'])
        self.assertEqual(json.loads((self.stage/'MENU_LINK_APPLY_RECEIPT.json').read_bytes())['state'],'ROLLED_BACK_AFTER_FAILURE')
    def test_precheck_failure_writes_no_production(self):
        self.java.side_effect=ValueError('synthetic precheck failure')
        with self.assertRaises(ValueError):self.apply()
        self.assertEqual(p.snapshot(self.root),self.body['before'])
        self.assertFalse((self.stage/'menu_link_backup').exists())
    def test_wrong_promotion_token_rejected(self):
        with self.assertRaises(ValueError):self.apply('wrong')
        self.assertEqual(p.snapshot(self.root),self.body['before'])
    def test_changed_review_body_rejected(self):
        self.plan['body']={**self.body,'head':'different'};self.save_plan()
        with self.assertRaises(ValueError):self.apply()
    def test_unapproved_plan_rejected(self):
        self.plan['state']='SIMULATION';self.save_plan()
        with self.assertRaises(ValueError):self.apply()
    def test_rollback_rejects_later_data_change(self):
        self.apply();(self.root/'data/protected.txt').write_bytes(b'newer user change')
        with self.assertRaises(ValueError):p.rollback(self.root,self.stage,self.token)
        self.assertEqual((self.root/'data/protected.txt').read_bytes(),b'newer user change')
    def test_rollback_rejects_tampered_backup(self):
        self.apply();(self.stage/'menu_link_backup/menu_assets.txt').write_bytes(b'tampered')
        with self.assertRaises(ValueError):p.rollback(self.root,self.stage,self.token)
        self.assertEqual(p.snapshot(self.root),self.body['after'])
    def test_dry_run_never_writes_production(self):
        with patch.object(p.subprocess,'run'):
            plan=p.dry_run(self.root,self.stage)
        self.assertEqual(p.snapshot(self.root),self.body['before'])
        self.assertEqual(plan['promotionToken'],self.token)
    def test_real_branch_guard_rejects_other_branch(self):
        self.branch_patch.stop()
        with patch.object(p,'git',return_value='main'):
            with self.assertRaises(ValueError):p.branch_guard(self.root)

if __name__=='__main__':unittest.main()
