import tempfile
import unittest
from pathlib import Path
import server

class ResolverTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        server.DB=str(Path(self.tmp.name)/"test.sqlite")
        server.CREATE_KEY="c"*48
        self.token="a"*43; self.owner="b"*43
        server.init()
        server.reserve(self.token,self.owner,server.CREATE_KEY)
    def tearDown(self): self.tmp.cleanup()
    def test_pending_registration_and_publish(self):
        self.assertFalse(server.public_state(self.token)["ready"])
        self.assertEqual(server.register(self.token,"+12025550100",True),{"registered":True})
        server.register(self.token,"+12025550100",True)
        self.assertEqual(server.read_owner(self.token,self.owner)["recipients"],["+12025550100"])
        link="https://photos.app.goo.gl/Example"
        self.assertEqual(server.publish(self.token,self.owner,link)["recipients"],["+12025550100"])
        self.assertEqual(server.public_state(self.token),{"ready":True,"link":link})
        self.assertEqual(server.register(self.token,"+12025550101",True),{"ready":True,"link":link})
    def test_unauthorized_and_revoke(self):
        with self.assertRaises(server.ApiError): server.register(self.token,"+12025550100",False)
        with self.assertRaises(server.ApiError): server.publish(self.token,"x"*43,"https://photos.app.goo.gl/Test")
        with self.assertRaises(server.ApiError): server.publish(self.token,self.owner,"https://evil.example")
        with self.assertRaises(server.ApiError): server.reserve("z"*43,self.owner,"wrong")
        server.register(self.token,"+12025550100",True)
        server.revoke(self.token,self.owner)
        with self.assertRaises(server.ApiError): server.public_state(self.token)
        with server.db() as c: self.assertEqual(c.execute("SELECT COUNT(*) FROM recipients").fetchone()[0],0)
    def test_expiry(self):
        with server.db() as c: c.execute("UPDATE videos SET expiry=0")
        with self.assertRaises(server.ApiError): server.public_state(self.token)

if __name__=="__main__": unittest.main()
