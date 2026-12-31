import unittest
from provision import addresses

class SetupTest(unittest.TestCase):
    def test_select_lan(self):
        link = "headroom://hub?id=foo&at=localhost:8750&at=192.168.1.5:8750&at=10.0.0.2:8750&cert="+"a"*64+"&code="+"b"*32
        self.assertEqual(addresses(link), ("foo", [("192.168.1.5",8750),("10.0.0.2",8750)],"a"*64,"b"*32))
        link = link.replace("&at=10.0.0.2:8750","")
        for bad in [link.replace("id=foo","id="),link+"&cert="+"c"*64,link.replace("192.168.1.5","127.0.0.1"),link.replace("192.168.1.5","bad@host")]:
            with self.assertRaises(ValueError):
                addresses(bad)

    def test_hotspot_restores_home_on_failure(self):
        from unittest.mock import patch, Mock
        from provision import travel_test
        port = Mock()
        with patch("provision.exchange",return_value=b"ok") as send, patch("provision.wait_for_route",side_effect=[None,SystemExit("failed"),None]):
            with self.assertRaises(SystemExit):
                travel_test(port, "fixture", "examplepass")
            self.assertEqual(send.call_args.args[1], {"home":True})

    def test_hotspot_sequence(self):
        from unittest.mock import patch, Mock, call
        from provision import travel_test
        port = Mock()
        with patch("provision.exchange",return_value=b"ok") as send, patch("provision.wait_for_route") as wait:
            travel_test(port, "fixture", "examplepass")
            self.assertEqual(wait.call_args_list, [call(port, route) for route in ("home", "outside", "outside", "home")])
            self.assertEqual(send.call_args_list, [
                call(port, {"home":True}),
                call(port, {"hotspot":True, "ssid":"fixture", "password":"examplepass"}),
                call(port, {"wrongSecret":True}),
                call(port, {"home":True}),
            ])

    def test_onepassword_only_reads_selected_wifi_fields(self):
        import io
        from contextlib import redirect_stdout
        from unittest.mock import patch
        from provision import router
        items = '[{"id":"a","title":"First","vault":{"id":"v"}},{"id":"b","title":"Second","vault":{"id":"v"}}]'
        with patch("builtins.input",return_value="2"), patch("subprocess.run") as run, redirect_stdout(io.StringIO()) as out:
            from subprocess import CompletedProcess
            run.side_effect = [CompletedProcess([],0,s) for s in (items,"fixture-ssid"," password ")]
            self.assertEqual(router(), ("fixture-ssid"," password "))
            self.assertEqual([c.args[0][-1] for c in run.call_args_list[1:]],
                             ["op://v/b/network_name","op://v/b/wireless_password"])
            self.assertNotIn("fixture-ssid",out.getvalue())
            self.assertNotIn(" password ",out.getvalue())

    def test_onepassword_failure_is_private(self):
        from unittest.mock import patch
        from provision import router
        with patch("subprocess.run") as run:
            run.return_value.returncode = 1
            run.return_value.stderr = "private data"
            with self.assertRaises(SystemExit) as error:
                router()
            self.assertNotIn("private data", str(error.exception))

    def test_plaintext_requires_explicit_consent(self):
        from provision import storage_options
        from unittest.mock import Mock, patch
        port = Mock()
        port.readline.return_value = b"Desk storage plaintext\n"
        for answer in ("", "n", "yes"):
            with patch("builtins.input", return_value=answer), self.assertRaises(SystemExit):
                storage_options(port)
        with patch("builtins.input", return_value="UNENCRYPTED") as prompt:
            self.assertEqual(storage_options(port), {"allowPlaintext": True})
            self.assertIn("Cloudflare", prompt.call_args.args[0])
        port.write.assert_called_with(b"!storage\n")

    def test_storage_never_downgrades_a_locked_pairing(self):
        from provision import storage_options
        from unittest.mock import Mock, patch
        port = Mock()
        with patch("builtins.input") as prompt:
            port.readline.return_value = b"Desk storage encrypted\n"
            self.assertEqual(storage_options(port), {})
            for reason in (b"locked", b"missing"):
                port.readline.return_value = b"Desk storage " + reason
                with self.assertRaises(SystemExit):
                    storage_options(port)
            prompt.assert_not_called()
