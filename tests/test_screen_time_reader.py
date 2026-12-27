import argparse
import datetime as dt
import sys
import unittest
from pathlib import Path
from zoneinfo import ZoneInfo

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'reader'))
import screen_time_reader as r

TZ = ZoneInfo('Asia/Tokyo')


def event(start, end, app, device='mac', domain='', title=''):
    desc = f"device={device}\napp={app}\napp_id={app}\nsource=test\nsegment_id=x"
    if domain:
        desc += f"\ndomain={domain}"
    if title:
        desc += f"\nwindow_title={title}\nurl=https://example.com/secret"
    return {'summary': app, 'description': desc,
            'start': {'dateTime': start}, 'end': {'dateTime': end}}


class ReaderTests(unittest.TestCase):
    def setUp(self):
        self.start = dt.datetime(2026, 12, 27, tzinfo=TZ)
        self.end = self.start + dt.timedelta(days=1)
        self.args = argparse.Namespace(include_system=False, include_titles=False,
                                       merge_gap_sec=120, min_minutes=1.0)

    def test_system_excluded_and_overlap_union(self):
        items = [
            event('2026-12-27T09:00:00+09:00', '2026-12-27T10:00:00+09:00', 'com.apple.carousel.clock', 'Apple Watch'),
            event('2026-12-27T09:00:00+09:00', '2026-12-27T09:30:00+09:00', 'ghostty'),
            event('2026-12-27T09:15:00+09:00', '2026-12-27T09:45:00+09:00', 'com.apple.mobilesafari', 'iPad Pro M2'),
        ]
        data = r.build(items, self.start, self.end, self.args)
        self.assertEqual(data['source']['excluded_system']['count'], 1)
        self.assertEqual(data['summary']['active_minutes_sum'], 60.0)
        self.assertEqual(data['summary']['wall_clock_minutes'], 45.0)
        self.assertEqual(data['by_app'][0]['name'], 'Ghostty')

    def test_adjacent_fragments_merge_and_titles_hidden(self):
        items = [
            event('2026-12-27T09:00:00+09:00', '2026-12-27T09:10:00+09:00', 'Safari', domain='x.com', title='秘密'),
            event('2026-12-27T09:11:00+09:00', '2026-12-27T09:20:00+09:00', 'Safari', domain='x.com', title='秘密'),
        ]
        data = r.build(items, self.start, self.end, self.args)
        self.assertEqual(len(data['timeline']), 1)
        self.assertEqual(data['timeline'][0]['category'], 'SNS')
        self.assertNotIn('window_title', data['timeline'][0])

    def test_clip_to_range(self):
        items = [event('2026-12-26T23:30:00+09:00', '2026-12-27T00:30:00+09:00', 'ghostty')]
        data = r.build(items, self.start, self.end, self.args)
        self.assertEqual(data['summary']['active_minutes_sum'], 30.0)


if __name__ == '__main__':
    unittest.main()
