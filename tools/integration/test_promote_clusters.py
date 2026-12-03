import contextlib
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import promote_clusters as clusters
from geo_common import canonical, read_json


class ClusterPromotionTest(unittest.TestCase):
    def test_candidate_validation_rejects_tampering(self):
        row={'restaurantId':'R1','lat':'3.12','lon':'101.66','zoneId':'Z001'}
        body=('\n'.join((clusters.SCHEMA,clusters.SOURCE,clusters.COMMENT,
                         'restaurantId|clusterId|status','R1|C300R-001|WALKING_UNVERIFIED'))+'\n').encode()
        self.assertEqual(1,clusters.validate_rows(body,[row],(1,1))['assigned'])
        with self.assertRaises(ValueError):
            clusters.validate_rows(body.replace(b'R1|C',b'R2|C'),[row],(1,1))

    def test_simulation_never_issues_token(self):
        with TemporaryDirectory() as temp:
            root=Path(temp)
            with patch.object(clusters,'snapshot',return_value={}), patch.object(clusters,'inputs',return_value=({},b'')):
                buffer=StringIO()
                with contextlib.redirect_stdout(buffer):
                    self.assertIsNone(clusters.dry_run(root,root,root,simulation=True))
                plan=read_json(root/'cluster_simulation.json')
                self.assertNotIn('token',plan)
                self.assertNotIn('--confirm',buffer.getvalue())

    def test_wrong_token_and_hash_mismatch_after_write_roll_back(self):
        with TemporaryDirectory() as temp:
            root=Path(temp).resolve()
            data=root/'data'
            work=root/'work'
            data.mkdir()
            work.mkdir()
            (data/clusters.TARGET).write_bytes(b'original')
            before=clusters.snapshot(root)
            body=dict(before=before)
            token=clusters.token_for(body)
            (work/'cluster_promotion_plan.json').write_bytes(canonical(dict(state='READY',body=body,token=token)))
            with self.assertRaisesRegex(ValueError,'Wrong token'):
                clusters.apply(root,root,work,'wrong')
            with patch.object(clusters,'inputs',return_value=(body,b'tampered')), patch.object(clusters,'mark_rollback'):
                with self.assertRaisesRegex(ValueError,'hashes disagree'):
                    clusters.apply(root,root,work,token)
            self.assertEqual(before,clusters.snapshot(root))
            self.assertFalse((work/'cluster_promotion_receipt.json').exists())

