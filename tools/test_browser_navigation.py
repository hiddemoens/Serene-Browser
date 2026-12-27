#!/usr/bin/env python3
"""Exercise popup and Android Back behavior on an unlocked portrait device.

For external-link cases, build and install tools/external-link-caller first.
"""

import argparse
import html
import re
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit
from xml.etree import ElementTree


CALLER = "org.serene.qa.externalcaller"
EXTERNAL_CASES = ("view-back", "view-expand", "custom-tab-back", "custom-tab-expand")


STYLE = """
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>button,a{position:fixed;top:10%;left:10%;width:80%;height:80%;
box-sizing:border-box;display:grid;place-items:center}</style>
"""


def fixture(path, case):
    child = f"/child?case={case}"
    marker = """
    const params = new URLSearchParams(location.search);
    const mark = event => fetch('/event?' + new URLSearchParams({
      case: params.get('case'), event
    }), {keepalive: true});
    """
    if path == "/external":
        return (STYLE + "<button>Test page state</button><script>" + marker + """
        addEventListener('pageshow', () => mark('external-visible'));
        let clicks = 0;
        document.querySelector('button').onclick = () => mark('external-click-' + ++clicks);
        </script>""").encode()
    if path == "/start":
        if case in {"padding", "redirect", "normal"}:
            body = f'<a href="/{case}?case={case}">Start history test</a>'
        elif case == "tab-back":
            body = f'<a href="{child}" target="_blank" rel="noopener">Open child tab</a>'
        else:
            body = "<button>Start popup test</button>"
        script = """
        let backgroundPopup;
        let backgroundClosed = false;
        let historyPopup;
        addEventListener('focus', () => mark('opener-focus'));
        addEventListener('pageshow', () => mark('opener-visible'));
        addEventListener('message', event => {
          if (event.origin === location.origin && event.data === 'signed-in') mark('callback');
        });
        document.querySelector('button,a').addEventListener('click', () => {
          mark('opener-click');
          const test = params.get('case');
          const target = '/child?case=' + test;
          if (test === 'direct') window.open(target, '_blank');
          if (test === 'popup-history') {
            if (!historyPopup) {
              historyPopup = window.open(target, '_blank');
            } else if (historyPopup.closed) {
              mark('history-popup-closed');
            }
          }
          if (test === 'background-close') {
            if (backgroundClosed) {
              mark('opener-still-active');
            } else if (backgroundPopup) {
              backgroundPopup.close();
              const timer = setInterval(() => {
                if (!backgroundPopup.closed) return;
                clearInterval(timer);
                backgroundClosed = true;
                mark('background-popup-closed');
              }, 300);
            } else {
              backgroundPopup = window.open(target, '_blank');
            }
          }
          if (test === 'blank' || test === 'empty') {
            const popup = test === 'blank' ? window.open('about:blank', '_blank') : window.open();
            if (!popup) {
              mark('blank-blocked');
              return;
            }
            setTimeout(() => { popup.location.href = target; }, 250);
          }
          if (test === 'blank-write') {
            const popup = window.open('', '_blank');
            if (!popup) {
              mark('blank-blocked');
              return;
            }
            popup.document.write(`<button style="position:fixed;inset:10%"
              onclick="opener.postMessage('signed-in', '*'); window.close()">Finish mock sign-in</button>`);
            popup.document.close();
            mark('blank-content-written');
          }
          if (test === 'burst') {
            const first = window.open(target, '_blank');
            const second = window.open(target + '&extra=1', '_blank');
            mark(first && !second ? 'burst-limited' : 'burst-unexpected');
          }
          if (test === 'ordinary') {
            window.close();
            setTimeout(() => mark('ordinary-still-open'), 400);
          }
          if (test === 'fullscreen') {
            document.documentElement.requestFullscreen().catch(() => mark('fullscreen-denied'));
          }
        });
        if (params.get('case') === 'fullscreen') {
          document.addEventListener('fullscreenchange', () => {
            mark(document.fullscreenElement ? 'fullscreen-entered' : 'fullscreen-exited');
          });
        }
        if (params.get('case') === 'viewport') {
          const report = () => {
            const width = document.documentElement.clientWidth;
            if (width > 0 && width === innerWidth && width === document.documentElement.scrollWidth
                && Math.abs(width - visualViewport.width) < 1 && visualViewport.scale === 1) {
              mark('viewport-matches');
            }
          };
          addEventListener('pageshow', report);
          visualViewport.addEventListener('resize', report);
        }
        const test = params.get('case');
        if (test === 'automatic' || test === 'automatic-blank' || test === 'automatic-link') {
          setTimeout(() => {
            const target = '/child?case=' + test;
            if (test === 'automatic-link') {
              const link = document.createElement('a');
              link.href = target;
              link.target = '_blank';
              document.body.append(link);
              link.click();
              link.remove();
              mark('automatic-link-attempted');
            } else {
              const popup = window.open(test === 'automatic-blank' ? 'about:blank' : target, '_blank');
              mark(popup ? 'automatic-opened' : 'automatic-blocked');
            }
          }, 300);
        }
        """
    elif path == "/child":
        body = "<button>Finish mock sign-in</button>"
        script = """
        mark(params.has('extra') ? 'extra-child' : 'child-loaded');
        addEventListener('pageshow', () => mark('child-visible'));
        document.querySelector('button').onclick = () => {
          if (params.get('case') === 'popup-history') {
            location.assign('/end?case=popup-history');
            return;
          }
          mark('close-called');
          if (opener) opener.postMessage('signed-in', location.origin);
          window.close();
          setTimeout(() => mark('child-still-open'), 600);
        };
        """
    elif path == "/padding":
        body = "<h1>Padded history</h1>"
        script = """
        for (let n = 1; n <= 6; n++) history.pushState({n}, '', '#step-' + n);
        mark('history-padded');
        """
    elif path == "/redirect":
        body = "<h1>Redirect hop</h1>"
        script = """
        addEventListener('pageshow', () => {
          mark('redirect-hop');
          setTimeout(() => location.assign('/end?case=redirect'), 250);
        });
        """
    elif path == "/normal":
        body = '<a href="/end?case=normal">Follow normal link</a>'
        script = "addEventListener('pageshow', () => mark('normal-visible'));"
    elif path == "/end":
        body = "<h1>Destination</h1>"
        script = "addEventListener('pageshow', () => mark('destination'));"
    else:
        return None
    return (f"<!doctype html>{STYLE}<title>Serene test {html.escape(case)}</title>"
            f"{body}<script>{marker}{script}</script>").encode()


class Events:
    def __init__(self):
        self.items = []
        self.changed = threading.Condition()

    def record(self, case, event):
        with self.changed:
            self.items.append((case, event))
            self.changed.notify_all()

    def position(self):
        with self.changed:
            return len(self.items)

    def wait(self, case, event, after=0):
        with self.changed:
            found = self.changed.wait_for(
                lambda: (case, event) in self.items[after:], timeout=8)
            if not found:
                seen = [item for name, item in self.items if name == case]
                raise AssertionError(f"{case}: missing {event}; received {seen}")

    def exclude(self, case, event, after=0):
        with self.changed:
            if (case, event) in self.items[after:]:
                raise AssertionError(f"{case}: unexpected {event}")


def handler_for(events):
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            request = urlsplit(self.path)
            query = parse_qs(request.query)
            case = query.get("case", [""])[0]
            if request.path == "/event":
                events.record(case, query.get("event", [""])[0])
                self.send_response(204)
                self.end_headers()
                return
            body = fixture(request.path, case)
            if body is None:
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *_):
            pass

    return Handler


class Phone:
    def __init__(self, adb, serial, package):
        self.command = [adb, "-s", serial]
        self.package = package
        self.component = f"{package}/org.serene.android.BrowserActivity"
        size = self.run("shell", "wm", "size")
        self.width, self.height = map(int, re.findall(r"(\d+)x(\d+)", size)[-1])
        if self.width >= self.height:
            raise RuntimeError("Run with the phone in portrait.")

    def run(self, *args):
        return subprocess.check_output(self.command + [str(arg) for arg in args],
                                       stderr=subprocess.STDOUT, text=True, timeout=15)

    def launch(self, port, case):
        output = self.run("shell", "am", "start", "-a", "android.intent.action.SEND",
                          "-t", "text/plain", "--es", "android.intent.extra.TEXT",
                          f"http://127.0.0.1:{port}/start?case={case}",
                          "-n", self.component)
        if "Error" in output:
            raise RuntimeError(output.strip())

    def wait_for_control(self, label, package):
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            xml = self.run("exec-out", "uiautomator", "dump", "/dev/tty")
            start = xml.find("<?xml")
            end = xml.find("</hierarchy>")
            if start != -1 and end != -1:
                tree = ElementTree.fromstring(xml[start:end + len("</hierarchy>")])
                for node in tree.iter("node"):
                    if (node.get("package") == package and node.get("enabled") == "true"
                            and label in (node.get("text"), node.get("content-desc"))):
                        left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
                        return (left + right) // 2, (top + bottom) // 2
        raise AssertionError(f"Missing enabled control {label!r} in {package}")

    def open_from_caller(self, url, custom):
        self.run("shell", "am", "start", "-S", "-n", f"{CALLER}/org.serene.qa.LinkCaller",
                 "--es", "url", url, "--es", "browser", self.package)
        label = "Launch Custom Tab" if custom else "Launch ACTION_VIEW"
        self.run("shell", "input", "tap", *self.wait_for_control(label, CALLER))

    def tap(self):
        # A document can report readiness before GeckoView presents it after a tab switch.
        time.sleep(1)
        self.run("shell", "input", "tap", self.width // 2, self.height // 2)

    def back(self):
        y = self.height // 2
        self.run("shell", "input", "swipe", 1, y, self.width // 3, y, 280)


def run_external_case(phone, events, port, case):
    start = events.position()
    custom = case.startswith("custom-tab")
    phone.open_from_caller(f"http://127.0.0.1:{port}/external?case={case}", custom)
    events.wait(case, "external-visible", start)
    expand = phone.wait_for_control("Open in Serene", phone.package)
    if case.endswith("-expand"):
        phone.run("shell", "input", "tap", *phone.wait_for_control("Test page state", phone.package))
        events.wait(case, "external-click-1", start)
        phone.run("shell", "input", "tap", *expand)
        phone.wait_for_control("Page menu", phone.package)
        phone.run("shell", "input", "tap", *phone.wait_for_control("Test page state", phone.package))
        events.wait(case, "external-click-2", start)
    phone.run("shell", "input", "keyevent", "KEYCODE_BACK")
    phone.wait_for_control("Custom Tab closed" if custom else "External link caller", CALLER)


def run_case(phone, events, port, case):
    start = events.position()
    phone.launch(port, case)
    events.wait(case, "opener-visible", start)
    if case.startswith("automatic"):
        expected = "automatic-link-attempted" if case == "automatic-link" else "automatic-blocked"
        events.wait(case, expected, start)
        events.exclude(case, "child-loaded", start)
        phone.tap()
        events.wait(case, "opener-click", start)
        return
    if case == "viewport":
        events.wait(case, "viewport-matches", start)
        return
    phone.tap()
    events.wait(case, "opener-click", start)
    if case == "ordinary":
        events.wait(case, "ordinary-still-open", start)
        return
    if case == "fullscreen":
        events.wait(case, "fullscreen-entered", start)
        phone.run("shell", "input", "keyevent", "KEYCODE_BACK")
        events.wait(case, "fullscreen-exited", start)
        events.exclude(case, "fullscreen-denied", start)
        return
    if case == "blank-write":
        events.wait(case, "blank-content-written", start)
        before_close = events.position()
        phone.tap()
        events.wait(case, "callback", before_close)
        events.wait(case, "opener-focus", before_close)
        return
    if case in {"padding", "redirect", "normal"}:
        if case == "padding":
            events.wait(case, "history-padded", start)
        else:
            if case == "normal":
                events.wait(case, "normal-visible", start)
                phone.tap()
            else:
                events.wait(case, "redirect-hop", start)
            events.wait(case, "destination", start)
        before_back = events.position()
        phone.back()
        destination = "normal-visible" if case == "normal" else "opener-visible"
        events.wait(case, destination, before_back)
        events.exclude(case, "redirect-hop", before_back)
        return
    events.wait(case, "child-loaded", start)
    if case == "background-close":
        phone.back()
        phone.tap()
        events.wait(case, "background-popup-closed", start)
        phone.tap()
        events.wait(case, "opener-still-active", start)
        return
    if case == "popup-history":
        phone.tap()
        events.wait(case, "destination", start)
        before_back = events.position()
        phone.back()
        events.wait(case, "child-visible", before_back)
        phone.back()
        phone.tap()
        events.wait(case, "history-popup-closed", before_back)
        return
    if case == "burst":
        events.wait(case, "burst-limited", start)
    before_return = events.position()
    if case in {"burst", "tab-back"}:
        phone.back()
        phone.tap()
        events.wait(case, "opener-click", before_return)
        events.wait(case, "child-loaded", before_return)
        phone.back()
        events.exclude(case, "extra-child", start)
        return
    phone.tap()
    events.wait(case, "close-called", before_return)
    events.wait(case, "callback", before_return)
    events.wait(case, "opener-focus", before_return)
    time.sleep(0.7)
    events.exclude(case, "child-still-open", before_return)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--package", default="org.serene.android.dev")
    cases = ("direct", "blank", "empty", "ordinary", "tab-back", "automatic",
             "automatic-blank", "automatic-link",
             "burst", "padding", "redirect", "normal", "fullscreen", "viewport",
             "blank-write", "background-close", "popup-history")
    parser.add_argument("--case", choices=cases + EXTERNAL_CASES, action="append", dest="cases")
    args = parser.parse_args()
    phone = Phone(args.adb, args.serial, args.package)
    events = Events()
    with ThreadingHTTPServer(("127.0.0.1", 0), handler_for(events)) as server:
        port = server.server_port
        threading.Thread(target=server.serve_forever, daemon=True).start()
        phone.run("reverse", f"tcp:{port}", f"tcp:{port}")
        failures = []
        try:
            phone.run("shell", "input", "keyevent", "KEYCODE_WAKEUP")
            for case in args.cases or cases:
                try:
                    if case in EXTERNAL_CASES:
                        run_external_case(phone, events, port, case)
                    else:
                        run_case(phone, events, port, case)
                    print(f"PASS {case}", flush=True)
                except AssertionError as error:
                    failures.append(error)
                    print(f"FAIL {error}", flush=True)
        finally:
            phone.run("reverse", "--remove", f"tcp:{port}")
            server.shutdown()
    return int(bool(failures))


if __name__ == "__main__":
    raise SystemExit(main())
