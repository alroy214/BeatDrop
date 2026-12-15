package com.alroy.beatdrop;
final class ShareMessageTest {
    public static void main(String[] args) {
        String link="https://photos.app.goo.gl/Abc", number="+12025550100";
        String message=ShareMessage.render("Hi! {link}\nEnjoy.",link);
        ok(message.equals("Hi! "+link+"\nEnjoy."));
        ok(ShareMessage.render("Hi",link).equals("Hi\n"+link));
        ok(ShareMessage.render("",link).equals(link));
        reject(() -> ShareMessage.render("{link} {link}",link));
        reject(() -> ShareMessage.validate("No link",link));
        String url="https://wa.me/12025550100?text=Hi%21%20https%3A%2F%2Fphotos.app.goo.gl%2FAbc%0AEnjoy.";
        ok(ProviderActionPolicy.draft("com.alroy.beatdrop",url,number,link,message));
        ok(!ProviderActionPolicy.draft("com.alroy.beatdrop",url,"+12025550101",link,message));
        ok(!ProviderActionPolicy.draft("com.alroy.beatdrop",url+"&bad=1",number,link,message));
        ok(ProviderActionPolicy.sameMessage(message,link,message));
        ok(!ProviderActionPolicy.sameMessage(link,link,message));
        Delivery.Item item=new Delivery.Item("content://media/external/video/media/1",number,link,message,Delivery.State.READY);
        ok(Delivery.begin(item).message().equals(message));
        ok(Delivery.reconcile(Delivery.begin(item),false).equals(item));
        System.out.println("SHARE_MESSAGE_POLICY_PASS");
    }
    private static void ok(boolean value) { if (!value) throw new AssertionError("Message policy"); }
    private static void reject(Runnable run) { try { run.run(); throw new AssertionError("Invalid message accepted"); } catch (IllegalArgumentException expected) {} }
}
