package com.alroy.beatdrop;
final class ProviderActionPolicyTest {
    public static void main(String[] args) {
        ok(ProviderActionPolicy.owner("com.alroy.beatdrop.preview"));
        ok(ProviderActionPolicy.owner("com.alroy.beatdrop"));
        ok(!ProviderActionPolicy.owner("com.google.android.apps.photos"));
        String host = "com.alroy.beatdrop.preview", number = "+12025550100";
        String link = "https://photos.app.goo.gl/Abc", url = "https://wa.me/12025550100?text=https%3A%2F%2Fphotos.app.goo.gl%2FAbc";
        ok(ProviderActionPolicy.draft(host,url,number,link));
        ok(!ProviderActionPolicy.draft(host,url,"+12025550101",link));
        ok(!ProviderActionPolicy.draft("com.example",url,number,link));
        ok(!ProviderActionPolicy.draft(host,url+"&x=1",number,link));
        ok(ProviderActionPolicy.recipient("+1 202 555 0100",number));
        ok(!ProviderActionPolicy.recipient("Dancer",number));
        ok(!ProviderActionPolicy.recipient("+12025550101",number));
        ok(ProviderActionPolicy.sameMessage(link,link));
        ok(!ProviderActionPolicy.sameMessage("Hello " + link,link));
    }
    private static void ok(boolean value) { if (!value) throw new AssertionError("Provider policy"); }
}
