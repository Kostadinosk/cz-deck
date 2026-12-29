import os, socket, sys, threading, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets"))
from bt_bridge import bridge


class BridgeTest(unittest.TestCase):
    def test_copies_both_ways_and_closes(self):
        server = socket.create_server(("127.0.0.1", 0))

        def echo():
            c, _ = server.accept()
            while data := c.recv(4096):
                c.sendall(data)
            c.close()

        threading.Thread(target=echo, daemon=True).start()
        phone, radio = socket.socketpair()
        t = threading.Thread(target=bridge, args=(radio.detach(), server.getsockname()), daemon=True)
        t.start()
        payload = os.urandom(200_000)
        threading.Thread(target=phone.sendall, args=(payload,), daemon=True).start()
        got = b""
        while len(got) < len(payload):
            got += phone.recv(65536)
        self.assertEqual(got, payload)
        phone.close()
        t.join(5)
        self.assertFalse(t.is_alive())
        server.close()


if __name__ == "__main__":
    unittest.main()
