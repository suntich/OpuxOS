import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('soak', Path(__file__).with_name('cast-soak.py'))
soak = importlib.util.module_from_spec(spec)
spec.loader.exec_module(soak)


class SamplingTest(unittest.TestCase):
    def test_ring_overlap_and_pending_sentinel(self):
        times = list(soak.present_times('16666667\n1 10000000 1\n1 20000000 2\n2 9223372036854775807 3'))
        self.assertEqual(soak.metrics(times * 2)['fps'], 100)
        self.assertEqual(soak.metrics(times)['p95_ms'], 10)
        self.assertFalse(soak.metrics([1, 1]))

    def test_regressions_require_matching_device_and_scenario(self):
        def report(fps, latency, device='a'):
            return dict(status='sampled', config={'host': device},
                        runs=[{'presentation': {'fps': fps, 'p95_ms': latency}}])
        self.assertEqual(soak.compare(report(94, 12), report(100, 10)), ['fps', 'p95_ms'])
        self.assertEqual(soak.compare(report(95, 11), report(100, 10)), [])
        with self.assertRaises(ValueError):
            soak.compare(report(100, 10, 'b'), report(100, 10))

    def test_logs_are_redacted(self):
        self.assertEqual(list(soak.events('peer=private OPALDESK_REMOTE_QUEUE_END sid=2 dropped=4 pending=1')),
                         [dict(event='REMOTE_QUEUE_END', sid=2, dropped=4, pending=1)])

    @patch.object(soak, 'adb')
    def test_resources_and_missing_fd_permission(self, adb):
        adb.return_value = 'VmRSS: 400 kB\nThreads: 12\nFD\nPermission denied\nCPU\n%CPU\n2.5\nDISPLAYS\none\ntwo'
        row = soak.device_sample('host', 55, 1)
        self.assertIsNone(row['fd'])
        self.assertEqual((row['rss_kb'], row['threads'], row['cpu_pct'], row['displays']), (400, 12, 2.5, 2))

    @patch.object(soak, 'adb')
    def test_ambiguous_process_is_rejected(self, adb):
        adb.return_value = '123 /system/bin/app_process /data/local/tmp io.github.lengsukq.opaldesk.daemon.OpalDeskDaemon\n'
        self.assertEqual(soak.daemon_pid('host'), 123)
        adb.return_value *= 2
        with self.assertRaises(ValueError):
            soak.daemon_pid('host')


if __name__ == '__main__':
    unittest.main()
