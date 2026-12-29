"""Serves a directory over HTTP, cutting the first N .deb responses off halfway. Logs each .deb request."""
import http.server
import os
import sys

root, cuts, log = sys.argv[1], int(sys.argv[2]), sys.argv[3]


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        global cuts
        path = os.path.join(root, self.path.split("/")[-1])
        if not os.path.isfile(path):
            self.send_error(404)
            return
        with open(path, "rb") as fh:
            data = fh.read()
        start = 0
        asked = self.headers.get("Range")
        if asked:
            start = int(asked.split("=")[1].split("-")[0])
        self.send_response(206 if asked else 200)
        if asked:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, len(data) - 1, len(data)))
        self.send_header("Content-Length", str(len(data) - start))
        self.send_header("Last-Modified", "Tue, 01 Dec 2026 05:26:58 GMT")
        self.end_headers()
        body = data[start:]
        if path.endswith(".deb"):
            with open(log, "a") as fh:
                fh.write("%d\n" % start)
            if cuts > 0:
                cuts -= 1
                self.wfile.write(body[: len(body) // 2])
                self.close_connection = True
                return
        self.wfile.write(body)

    def log_message(self, *args):
        pass


server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
print(server.server_address[1], flush=True)
server.serve_forever()
