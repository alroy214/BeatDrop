package com.alroy.beatdrop;

import com.alroy.beatdrop.PhotosBackupResolver.DexClass;
import com.alroy.beatdrop.PhotosBackupResolver.DexMethod;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Issue #93 slices 2-3: link capture parsing, fail-closed receiver
 * resolution, and exact-clip link association. Synthetic fixtures only.
 */
public final class PhotosLinkSliceTest {
    private static int assertions;
    private static void check(boolean value) {
        assertions++;
        if (!value) throw new AssertionError("assertion " + assertions);
    }

    private static final String LINK = "https://photos.app.goo.gl/Abc_123";
    private static final String CLIP = "content://media/external/video/media/42";
    private static final String OTHER = "content://media/external/video/media/43";

    public static void main(String[] args) {
        captureParsing();
        resolverDirect();
        association();
        System.out.println("PASS: " + assertions + " Photos link slice assertions");
    }

    private static void captureParsing() {
        var parsed = PhotosLinkCapture.parseLinkShare(
                "LinkShare(shortUrl=" + LINK
                        + ", envelopeLocalId=SECRET_ID, isNewLinkShare=true)");
        check(parsed.isPresent());
        check(parsed.get().shortUrl().equals(LINK));
        check(parsed.get().isNewLinkShare());
        check(!parsed.get().logLine().contains(LINK));
        check(!parsed.get().logLine().contains("SECRET_ID"));
        check(PhotosLinkCapture.parseLinkShare(
                "LinkShare(shortUrl=https://evil.invalid/x"
                        + ", envelopeLocalId=y, isNewLinkShare=false)").isEmpty());
        check(PhotosLinkCapture.parseLinkShare("LinkShare(shortUrl=" + LINK + ")")
                .isEmpty());
        check(PhotosLinkCapture.parseLinkShare(null).isEmpty());
        check(PhotosLinkCapture.parseLinkShare("Other(shortUrl=" + LINK
                + ", envelopeLocalId=y, isNewLinkShare=true)").isEmpty());

        check(PhotosLinkCapture.fromShareText("watch this " + LINK + " please")
                .map(c -> c.shortUrl().equals(LINK)).orElse(false));
        check(PhotosLinkCapture.fromShareText(LINK + " " + LINK).isPresent());
        check(PhotosLinkCapture.fromShareText(
                LINK + " https://photos.app.goo.gl/Other_9").isEmpty());
        check(PhotosLinkCapture.fromShareText("no link here").isEmpty());
        check(PhotosLinkCapture.fromShareText(null).isEmpty());
    }

    private static DexMethod method(String name, List<String> params,
            String... anchors) {
        return new DexMethod(name, params, "V", Set.of(anchors));
    }

    private static DexClass cls(String name, List<DexMethod> methods) {
        return new DexClass(name, false, List.of(), List.of(), methods, Set.of());
    }

    private static List<DexClass> fixture() {
        List<DexClass> classes = new ArrayList<>();
        classes.add(cls("Llinkshare;", List.of(
                method("toString", List.of(), PhotosLinkResolver.ANCHOR_LINK_SHARE))));
        classes.add(cls("Lvm;", List.of(
                method("<clinit>", List.of(), PhotosLinkResolver.ANCHOR_REFINEMENT_VM),
                method("h", List.of("Llinkshare;"),
                        PhotosLinkResolver.ANCHOR_LINK_EXTRA),
                method("n", List.of("Llinkshare;", "Ljava/lang/String;")))));
        classes.add(cls("Lunrelated;", List.of(
                method("x", List.of("Llinkshare;")))));
        return classes;
    }

    private static void resolverDirect() {
        var resolved = PhotosLinkResolver.resolve(fixture());
        check(resolved.isPresent());
        check(resolved.get().linkShareClass().equals("Llinkshare;"));
        check(resolved.get().receivers().size() == 2);
        check(resolved.get().receivers().stream()
                .allMatch(r -> r.ownerClass().equals("Lvm;")
                        && r.linkShareArgIndex() == 0));

        var dup = fixture();
        dup.add(cls("Llinkshare2;", List.of(
                method("toString", List.of(), PhotosLinkResolver.ANCHOR_LINK_SHARE))));
        check(PhotosLinkResolver.resolve(dup).isEmpty());

        var noReceiver = fixture();
        noReceiver.removeIf(c -> c.name().equals("Lvm;"));
        check(PhotosLinkResolver.resolve(noReceiver).isEmpty());
        check(PhotosLinkResolver.resolve(List.of()).isEmpty());
        check(PhotosLinkResolver.resolve(null).isEmpty());
    }

    private static DeliveryRequest.Item pending(String clip, String number) {
        return DeliveryRequest.capture(clip, DeliveryChannel.WHATSAPP_DRAFT, number,
                1_700_000_000_000L);
    }

    private static PhotosBackupEvent event(String clip, boolean mediaKey,
            boolean locked, boolean priv) {
        return new PhotosBackupEvent("dedup", clip, mediaKey, locked, priv);
    }

    private static void association() {
        var capture = new PhotosLinkCapture(LINK, true);
        var items = List.of(pending(CLIP, "+972500000001"),
                pending(CLIP, "+972500000002"), pending(OTHER, "+972500000003"));

        var result = PhotosLinkAssociation.associate(
                items, event(CLIP, true, false, false), capture);
        check(result.outcome() == PhotosLinkAssociation.Outcome.ASSOCIATED);
        check(result.associated() == 2);
        check(result.items().get(0).state() == DeliveryRequest.State.READY);
        check(result.items().get(0).link().equals(LINK));
        check(result.items().get(2).state() == DeliveryRequest.State.PENDING_LINK);
        check(items.get(0).state() == DeliveryRequest.State.PENDING_LINK);

        check(PhotosLinkAssociation.associate(items,
                event(OTHER, false, false, false), capture).outcome()
                == PhotosLinkAssociation.Outcome.EVENT_NOT_ELIGIBLE);
        check(PhotosLinkAssociation.associate(items,
                event(CLIP, true, true, false), capture).outcome()
                == PhotosLinkAssociation.Outcome.EVENT_NOT_ELIGIBLE);
        check(PhotosLinkAssociation.associate(items,
                event(CLIP, true, false, true), capture).outcome()
                == PhotosLinkAssociation.Outcome.EVENT_NOT_ELIGIBLE);
        check(PhotosLinkAssociation.associate(
                List.of(pending(OTHER, "+972500000003")),
                event(CLIP, true, false, false), capture).outcome()
                == PhotosLinkAssociation.Outcome.NO_PENDING_ITEMS);
        check(PhotosLinkAssociation.associate(items,
                event(CLIP, true, false, false),
                new PhotosLinkCapture(
                        "https://drive.google.com/file/d/Abc_123456/view", false))
                .outcome() == PhotosLinkAssociation.Outcome.LINK_NOT_PHOTOS);

        // Conflicting link already bound to the clip: change nothing.
        var bound = List.of(DeliveryRequest.associateLink(
                        pending(CLIP, "+972500000001"),
                        "https://photos.app.goo.gl/Other_9"),
                pending(CLIP, "+972500000002"));
        var conflict = PhotosLinkAssociation.associate(
                bound, event(CLIP, true, false, false), capture);
        check(conflict.outcome() == PhotosLinkAssociation.Outcome.CONFLICTING_LINK);
        check(conflict.items().get(1).state()
                == DeliveryRequest.State.PENDING_LINK);
    }
}
