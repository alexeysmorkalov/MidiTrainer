import socket
import threading
import unittest
from unittest.mock import patch
import lab


class Tests(unittest.TestCase):
    def test_queue(self):
        def row(text, name=lab.OWNER, time=1):
            return dict(body='MT1 '+text, user=dict(login=name), created_at=1, updated_at=time)
        self.assertEqual(lab.jobs([row('000001 echo'), row('000001 result TIMEOUT'),
                         row('000002 flash'), row('000003 echo','other'),row('000004 echo',time=2),
                         row('000005 probe'),row('000005 probe'),row('000006 echo; bash')]),
                         [('000005','probe')])

    def test_image(self):
        lab.validate(lab.IMAGE.read_bytes())
        with self.assertRaises(ValueError):
            lab.validate(b'wrong')

    def test_echo(self):
        for good in (True,False):
            a,b = socket.socketpair()
            with a,b:
                def respond():
                    msg = b.recv(6)
                    b.sendall(msg if good else b'xxxxxx')
                t = threading.Thread(target=respond)
                t.start()
                if good:
                    self.assertEqual(lab.exchange(a.fileno()),'ECHO_OK')
                else:
                    with self.assertRaisesRegex(ValueError,'MISMATCH'):
                        lab.exchange(a.fileno())
                t.join()

    def test_board(self):
        with patch.object(lab,'devices',side_effect=[[1,2],[]]):
            self.assertEqual(lab.check('echo'),'NO_UNIQUE_BOARD')
        with patch.object(lab,'devices',side_effect=[[1],[]]):
            self.assertEqual(lab.check('echo'),'BOOT')

    def test_port(self):
        from pathlib import Path
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            base = Path(d)
            midi = base/'target'/'midiC3D0'
            midi.mkdir(parents=True)
            with patch.object(Path,'glob',return_value=[midi,base/'other'/'midiC4D0']):
                self.assertEqual(lab.port(midi.parent).name,'midiC3D0')

    def test_watch(self):
        incoming = '[{"body":"MT1 000001 echo","user":{"login":"alexeysmorkalov"},"updated_at":"x","created_at":"x"}]'
        with patch.object(lab,'command',side_effect=[lab.OWNER,incoming+'\n[]','']) as run, \
             patch.object(lab,'check', return_value='ECHO_OK'), \
             patch.object(lab.time,'monotonic',side_effect=[0,1,65]), \
             patch.object(lab.time,'sleep'), patch('builtins.print'):
            lab.watch(1)
            self.assertIn('body=MT1 000001 result ECHO_OK',run.call_args.args)
