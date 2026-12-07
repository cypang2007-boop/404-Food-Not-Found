"""Offline Google key and retention checks; no network or real keys."""
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
from contextlib import redirect_stdout
from io import StringIO
from collections import defaultdict
import json
import unittest
import google_places_pilot as g

class GoogleRetentionTests(unittest.TestCase):
    def test_no_environment_key_does_not_request(self):
        with patch.dict(g.os.environ,{},clear=True),patch.object(g,'json_request') as request,redirect_stdout(StringIO()):
            self.assertEqual(g.main([]),0)
            request.assert_not_called()
    def test_staging_writer_only_ids_and_link_metadata(self):
        with TemporaryDirectory() as d:
            path=Path(d)/'restaurant_links.txt';g.write_links(path,[('R00001','mockPlaceId')])
            lines=path.read_text().splitlines()
            self.assertEqual(lines[1],g.LINK_HEADER)
            self.assertEqual(lines[2].split('|')[:3],['R00001','mockPlaceId','CANDIDATE'])
            self.assertEqual(len(lines[2].split('|')),4)
    def test_live_values_are_reduced_to_availability_only(self):
        outlet=dict(restaurantId='R00001',name='Fixture Cafe',brand='',address='Fixture address',coordinate=(3.12,101.65))
        record=dict(id='mockPlaceId',displayName={'text':'SECRET GOOGLE NAME'},location={'latitude':3.12,'longitude':101.65},formattedAddress='SECRET GOOGLE ADDRESS')
        detail=dict(nationalPhoneNumber='SECRET GOOGLE PHONE',websiteUri='https://secret.invalid',regularOpeningHours={'weekdayDescriptions':['SECRET HOURS']})
        reports=[]
        with patch.object(g,'match_search',return_value=(g.CONFIRMED,'mockPlaceId')):
            links=g.run_pilot([outlet],defaultdict(list),lambda path,mask,payload: {'places':[record]} if path==':searchText' else detail,1,reports.append)
        self.assertEqual(links,[('R00001','mockPlaceId')])
        output=json.dumps(reports)
        self.assertNotIn('SECRET',output);self.assertNotIn('secret.invalid',output)
    def test_environment_key_is_used_without_printing(self):
        with TemporaryDirectory() as d:
            with patch.dict(g.os.environ,{g.KEY_ENV:'mock-not-a-real-key'},clear=True),patch.object(g,'ROOT',Path(d)),patch.object(g,'local_inputs',return_value=([],{})),patch.object(g,'run_pilot',side_effect=lambda outlets,names,send,cap,emit: (send(':searchText','places.id',{}),[])[1]) as run,patch.object(g,'json_request',return_value={}) as request,redirect_stdout(StringIO()) as output:
                self.assertEqual(g.main([]),0)
                self.assertNotIn('mock-not-a-real-key',output.getvalue())
                run.assert_called_once()
                self.assertEqual(request.call_args.args[1],'mock-not-a-real-key')

if __name__=='__main__':unittest.main()
