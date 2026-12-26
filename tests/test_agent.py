import datetime as dt
import sys
import unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'mac'))
import agent

class SegmentTests(unittest.TestCase):
    def setUp(self):
        self.s = agent.Segmenter()
        self.t = dt.datetime(2026, 12, 27, 12, tzinfo=dt.timezone.utc)

    def test_key_change_closes_but_title_change_does_not(self):
        self.assertIsNone(self.s.sample(self.t, 'Safari', 'safari.id', 'example.com', 'One', 3))
        self.assertIsNone(self.s.sample(self.t + dt.timedelta(seconds=5), 'Safari', 'safari.id', 'example.com', 'Two', 8))
        self.assertEqual(self.s.current['title_changes'], 1)
        closed = self.s.sample(self.t + dt.timedelta(seconds=10), 'Code', 'vscode', '', '', 0)
        self.assertEqual(closed['summary'], 'example.com')
        self.assertIn('window_title=Two', closed['description'])
        self.assertIn('title_changes=1', closed['description'])
        self.assertEqual(closed['extendedProperties']['private']['idle_sec'], '8')

    def test_event_payload_and_stable_id(self):
        event = self.s.sample(self.t, 'Code', 'vscode', idle=2)
        self.assertIsNone(event)
        first = self.s.close(self.t + dt.timedelta(seconds=5))
        self.assertRegex(first['id'], r'^[a-v0-9]{52}$')
        self.assertEqual(first['id'], agent.event_id(first['description'].split('segment_id=')[1]))
        self.assertEqual(first['summary'], 'Code')
        self.assertEqual(first['extendedProperties']['private']['source'], agent.SOURCE)
        self.assertIn('app_id=vscode', first['description'])

    def test_idle_crossing_splits_segment(self):
        self.s.sample(self.t, 'Yab', 'yab.id', 'x.com', '', 10)
        closed = self.s.sample(self.t + dt.timedelta(seconds=130), 'Yab', 'yab.id', 'x.com', '', 130)
        self.assertIsNotNone(closed)
        self.assertEqual(closed['extendedProperties']['private']['idle_sec'], '10')
        idle_seg = self.s.close(self.t + dt.timedelta(seconds=300))
        self.assertEqual(idle_seg['extendedProperties']['private']['idle_sec'], '130')

    def test_path_class_and_device(self):
        self.assertEqual(agent.parse_url('https://x.com/notifications'), ('x.com', 'notifications'))
        self.assertEqual(agent.parse_url('https://x.com/home'), ('x.com', 'home'))
        self.assertEqual(agent.parse_url('https://www.instagram.com/direct/inbox/'), ('instagram.com', 'direct'))
        seg = agent.Segmenter(device='macbook')
        seg.sample(self.t, 'yab', 'yab.id', 'x.com', '', 0, path='notifications')
        closed = seg.sample(self.t + dt.timedelta(seconds=30), 'yab', 'yab.id', 'x.com', '', 0, path='home')
        self.assertEqual(closed['extendedProperties']['private']['device'], 'macbook')
        self.assertEqual(closed['extendedProperties']['private']['path'], 'notifications')
        self.assertIn('device=macbook', closed['description'])

if __name__ == '__main__': unittest.main()
