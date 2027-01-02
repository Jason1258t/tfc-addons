"""Portable, offline profile checks. Never install into a client."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from network_1245 import checksums, compare, delta, digest, expected, portable
from receipts import FILES


class Profile(unittest.TestCase):
    def test_pinned_input(self):
        manifest = FILES/'6dff.manifest.json'
        rows = expected(manifest)
        data = checksums(rows)
        self.assertEqual(portable(data),rows)
        change = delta(rows,expected(manifest,True))
        self.assertEqual(len(change),6)
        self.assertEqual(sum(name.startswith('mods/') for name in change),4)
        for bad in (data[:-1], data.replace(b'\n',b'\r\n'), data+b'../outside', checksums(change)):
            with self.assertRaises(ValueError):
                portable(bad)

    def test_isolated_copy(self):
        with TemporaryDirectory() as d:
            root = Path(d).resolve()/'client'
            rows = {}
            for name in ['config/ftbquests/quests/book','mods/game.jar','kubejs/script']:
                path = root/name
                path.parent.mkdir(parents=True)
                path.write_bytes(b'copy')
                rows[name] = digest(path)
            self.assertEqual(compare(rows,root),[])
            extra = root/'mods/devtest.jar'
            extra.write_bytes(b'extra')
            self.assertIn('unexpected mods/devtest.jar',compare(rows,root))
            extra.unlink()
            path.write_bytes(b'changed')
            self.assertIn('missing or changed kubejs/script',compare(rows,root))
            path.write_bytes(b'copy')
            alias = root.parent/'alias'
            alias.symlink_to(root,target_is_directory=True)
            self.assertTrue(compare(rows,alias)[0].startswith('linked directory'))
            (root/'kubejs/loop').symlink_to(root,target_is_directory=True)
            self.assertEqual(compare(rows,root),['linked kubejs/loop'])


if __name__ == '__main__':
    unittest.main()
