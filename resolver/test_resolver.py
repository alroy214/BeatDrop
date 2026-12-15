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
    def test_only_a_pending_qr_can_receive_a_drive_video(self):
        link="https://drive.google.com/file/d/Video_123/view"
        for bogus in (link+"?next=evil", link+"#example",
                      "https://drive.google.com.evil.test/file/d/Video_123/view",
                      "https://www.googleapis.com/upload/drive/v3/files?upload_id=opaque"):
            with self.assertRaises(server.ApiError): server.publish(self.token,self.owner,bogus)
        self.assertFalse(server.public_state(self.token)["ready"])
        self.assertEqual(server.publish(self.token,self.owner,link)["ready"],True)
        self.assertEqual(server.publish(self.token,self.owner,link)["ready"],True)
        self.assertEqual(server.public_state(self.token),{"ready":True,"link":link})
        with self.assertRaises(server.ApiError) as err:
            server.publish(self.token,self.owner,"https://photos.app.goo.gl/Replace")
        self.assertEqual(err.exception.status,409)
        other="z"*43
        server.reserve(other,self.owner,server.CREATE_KEY)
        server.publish(other,self.owner,"https://photos.app.goo.gl/Original")
        with self.assertRaises(server.ApiError) as old_video:
            server.publish(other,self.owner,link)
        self.assertEqual(old_video.exception.status,409)
    def test_unauthorized_and_revoke(self):
        with self.assertRaises(server.ApiError): server.register(self.token,"+12025550100",False)
        with self.assertRaises(server.ApiError): server.publish(self.token,"x"*43,"https://photos.app.goo.gl/Test")
        with self.assertRaises(server.ApiError): server.publish(self.token,self.owner,"https://evil.example")
        with self.assertRaises(server.ApiError): server.reserve("z"*43,self.owner,"wrong")
        server.register(self.token,"+12025550100",True)
        server.revoke(self.token,self.owner)
        with self.assertRaises(server.ApiError): server.public_state(self.token)
        with server.db() as c: self.assertEqual(c.execute("SELECT COUNT(*) FROM recipients").fetchone()[0],0)
    def test_browser_push_after_publication(self):
        old=(server.VAPID_PUBLIC,server.VAPID_PRIVATE,server.VAPID_SUBJECT)
        server.VAPID_PUBLIC,server.VAPID_PRIVATE,server.VAPID_SUBJECT="public","private","mailto:owner@example.test"
        try:
            subscription={"endpoint":"https://fcm.googleapis.com/fcm/send/test","keys":{"p256dh":"a"*87,"auth":"b"*22}}
            server.subscribe(self.token,subscription)
            server.subscribe(self.token,subscription)
            with self.assertRaises(server.ApiError): server.subscribe(self.token,{**subscription,"endpoint":"https://127.0.0.1/test"})
            sent=[]
            sender=lambda sub,token:sent.append((sub,token))
            server.deliver_pending(sender)
            self.assertEqual(sent,[])
            server.publish(self.token,self.owner,"https://photos.app.goo.gl/Test")
            server.deliver_pending(sender)
            server.deliver_pending(sender)
            self.assertEqual(sent,[(subscription,self.token)])
        finally:
            server.VAPID_PUBLIC,server.VAPID_PRIVATE,server.VAPID_SUBJECT=old
    def test_expiry(self):
        with server.db() as c: c.execute("UPDATE videos SET expiry=0")
        with self.assertRaises(server.ApiError): server.public_state(self.token)

if __name__=="__main__": unittest.main()
