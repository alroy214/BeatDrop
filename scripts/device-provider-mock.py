"""Test the real embedded Xposed hooks against isolated offline fixtures, not vendor apps."""
import importlib.util
import os
from pathlib import Path
import re
import time

spec = importlib.util.spec_from_file_location("local_share", Path(__file__).with_name("device-local-share.py"))
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)
adb, until, snapshot, nodes, tap = ui.adb, ui.until, ui.snapshot, ui.nodes, ui.tap
PACKAGE = os.environ["PACKAGE"]
PHOTOS = "com.alroy.beatdrop.fixture.photos"
WA = "com.alroy.beatdrop.fixture.whatsapp"
CLASS = "com.alroy.beatdrop.fixtures.ProviderFixture"
VIDEO = ui.VIDEOS[0]
LINK = "https://photos.app.goo.gl/BeatDropSyntheticFixture"

def guard():
    assert re.fullmatch(r"emulator-\d+", adb("get-serialno").strip())
    assert adb("shell","getprop","ro.kernel.qemu").strip()=="1"
    assert adb("shell","getprop","ro.build.version.sdk").strip()=="37"
    assert adb("shell","getprop","ro.build.type").strip()=="userdebug"
    assert adb("shell","getenforce").strip()=="Enforcing"
    for pkg in (PHOTOS,WA):
        info=adb("shell","dumpsys","package",pkg)
        assert CLASS in info and "android.permission.INTERNET" not in info, "Refuse non-fixture package"

def configure(pkg,scenario):
    adb("shell","am","force-stop",pkg)
    out=adb("shell","am","start","-W","-n",pkg+"/"+CLASS,"-a","fixture.configure","--es","scenario",scenario)
    assert "Status: ok" in out
    until("fixture config",lambda:nodes(snapshot(),"FIXTURE_CONFIGURED"))
    adb("shell","am","force-stop",pkg)

def settings_button():
    def show():
        adb("shell","am","force-stop",PHOTOS)
        out=adb("shell","am","start","-W","-n",PHOTOS+"/"+CLASS,"-a","fixture.settings")
        assert "Status: ok" in out
        until("one injected event button",lambda:len(nodes(snapshot(),"BeatDrop"))==1)
    show()
    root=snapshot()
    settings=nodes(root,"Photos settings")
    injected=nodes(root,"BeatDrop")
    assert len(settings)==len(injected)==1
    def box(node):
        return tuple(map(int,re.findall(r"\d+",node.get("bounds",""))))
    sx,sy,sr,sb=box(settings[0]); bx,by,br,bb=box(injected[0])
    assert by>=sb and bx<=sr and br>=sx,"Button not adjacent below fixture settings"
    tap("Photos settings",button=True)
    until("original settings preserved",lambda:nodes(snapshot(),"ORIGINAL_SETTINGS_CLICKED"))
    assert len(nodes(snapshot(),"BeatDrop"))==1
    tap("BeatDrop",button=True)
    until("BeatDrop event confirmation",lambda:ui.is_foreground(re.escape(PACKAGE)+r"/.*MainActivity") and nodes(snapshot(),"Cancel") and nodes(snapshot(),"Start event"))
    tap("Cancel",button=True)
    show()
    assert len(nodes(snapshot(),"BeatDrop"))==1
    print("PASS: actual injected fixture button adjacent to settings, original settings preserved, event mode reached, no duplicates after restart",flush=True)

def library():
    adb("shell","am","force-stop",PACKAGE)
    ui.start_library(PACKAGE)
    until("fixture video in BeatDrop",lambda:nodes(snapshot(),VIDEO,starts=True))

def longpress():
    def position():
        for n in nodes(snapshot(),VIDEO,starts=True):
            m=re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",n.get("bounds",""))
            if m:
                x,y,x2,y2=map(int,m.groups())
                return (x+x2)//2,(y+y2)//2
    x,y=until("synthetic video bounds",position)
    adb("shell","input","swipe",str(x),str(y),str(x),str(y),"900")

def photos_menu():
    longpress()
    tap("Google Photos link")

def start_photos():
    photos_menu()
    tap("Create link with Xposed (experimental)")
    tap("OK",button=True)

def back():
    adb("shell","input","keyevent","KEYCODE_BACK")

def no_action(pkg,label):
    until("fixture foreground",lambda:ui.is_foreground(re.escape(pkg)+r"/"))
    # Full bounded attempt must expire without the forbidden action.
    time.sleep(22)
    assert nodes(snapshot(),label), "Unexpected fixture state"
    assert not nodes(snapshot(),"FIXTURE_CREATE_LINK_ONCE")
    assert not nodes(snapshot(),"SYNTHETIC_SEND_COUNT=1")

def enter_number():
    # The recipient dialog can be obscured by the IME or have a stale
    # prefilling value. Verify the actual field before submitting.
    def field():
        # ElementTree leaf nodes are false in boolean context on Python 3.14.
        # Return a nonempty list, not the leaf itself, to the polling helper.
        fields=[n for n in snapshot().iter("node")
                if n.get("class","").endswith("EditText") and n.get("enabled")=="true"
                and n.get("package")==PACKAGE]
        return fields if len(fields)==1 else []
    try:
        n=until("WhatsApp recipient field",field)[0]
    except AssertionError:
        print("RECIPIENT_DIALOG_VISIBLE="+repr([(n.get("class"),n.get("text"),n.get("bounds")) for n in snapshot().iter("node") if n.get("text") or n.get("class","").endswith("EditText")]),flush=True)
        raise
    if n.get("text")!="+12025550100":
        m=re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",n.get("bounds",""))
        assert m,"Recipient input bounds missing"
        x,y,x2,y2=map(int,m.groups())
        adb("shell","input","tap",str((x+x2)//2),str((y+y2)//2))
        adb("shell","input","keyevent","KEYCODE_MOVE_END")
        prior=n.get("text","")
        # UIAutomator exposes an empty EditText hint as text; it is not input.
        if prior!="+ country code and phone number":
            for _ in range(len(prior)):
                adb("shell","input","keyevent","KEYCODE_DEL")
        adb("shell","input","text","+12025550100")
    until("exact international test number in field",lambda: any(n.get("class","").endswith("EditText") and n.get("text")=="+12025550100" for n in snapshot().iter("node")))

def queue_review():
    tap("+12025550100",starts=True)
    tap("WhatsApp",button=True)
    tap("Attempt send with Xposed",button=True)

def main():
    guard()
    settings_button()
    configure(PHOTOS,"no-backup")
    library()
    start_photos()
    no_action(PHOTOS,"Not backed up")
    back()
    until("library returns after unsupported Photos state",lambda:nodes(snapshot(),"Local videos"))
    print("PASS: no link when backup evidence missing",flush=True)
    configure(PHOTOS,"success")
    library()
    start_photos()
    until("provider returned synthetic URL to BeatDrop",
          lambda:any(LINK in n.get("text","") for n in snapshot().iter("node")))
    tap("Save link",button=True)
    until("library after saving synthetic link",lambda:nodes(snapshot(),"Local videos"))
    print("PASS: real Xposed Photos hook returned synthetic URL",flush=True)
    # Exercise the real queue flow directly with an explicit international
    # number; this lab is testing the provider, not recipient prefilling.
    photos_menu()
    tap("Open WhatsApp draft")
    enter_number()
    print("PASS: actual recipient field contains exact synthetic number",flush=True)
    tap("OK",button=True)
    try:
        tap("Add to queue",button=True)
    except AssertionError:
        print("QUEUE_DIALOG_VISIBLE_LABELS="+repr([n.get("text") for n in snapshot().iter("node") if n.get("text")]),flush=True)
        raise
    until("ready queue row",lambda:any(n.get("text","").startswith("+12025550100") and "Ready to open" in n.get("text","") for n in snapshot().iter("node")))
    # Start with mismatched recipient. Nothing can send, and outcome stays under review.
    configure(WA,"wrong-recipient")
    library()
    tap("Sharing queue",button=True)
    queue_review()
    no_action(WA,"+12025550101")
    back()
    until("review required after wrong recipient",lambda:any("Review required" in n.get("text","") for n in snapshot().iter("node")))
    print("PASS: wrong recipient blocked",flush=True)
    tap("+12025550100",starts=True)
    tap("I did not send it",button=True)
    tap("OK",button=True)
    configure(WA,"success")
    library()
    tap("Sharing queue",button=True)
    queue_review()
    until("one synthetic send click",lambda:nodes(snapshot(),"SYNTHETIC_SEND_COUNT=1"))
    time.sleep(2)
    assert nodes(snapshot(),"SYNTHETIC_SEND_COUNT=1")
    back()
    until("queue remains review required after click",lambda:any("Review required" in n.get("text","") for n in snapshot().iter("node")))
    print("PASS: real Xposed WhatsApp hook clicked once, no false delivery",flush=True)
    print("ACCOUNTLESS_MOCK_PROVIDER_VALIDATED=true",flush=True)

if __name__=="__main__":main()
