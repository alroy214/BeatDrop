package com.alroy.beatdrop;
final class CapabilityTierTest {
    public static void main(String[] args) {
        // Module loaded wins; passive or verified root is the root tier;
        // unchecked / not-found stays normal and never claims root.
        expect(CapabilityTier.resolve(true, CapabilityTier.RootState.NOT_CHECKED)
                == CapabilityTier.Tier.XPOSED);
        expect(CapabilityTier.resolve(true, CapabilityTier.RootState.GRANTED)
                == CapabilityTier.Tier.XPOSED);
        expect(CapabilityTier.resolve(false, CapabilityTier.RootState.PRESENT)
                == CapabilityTier.Tier.ROOT);
        expect(CapabilityTier.resolve(false, CapabilityTier.RootState.GRANTED)
                == CapabilityTier.Tier.ROOT);
        expect(CapabilityTier.resolve(false, CapabilityTier.RootState.DENIED)
                == CapabilityTier.Tier.ROOT);
        expect(CapabilityTier.resolve(false, CapabilityTier.RootState.NOT_CHECKED)
                == CapabilityTier.Tier.NORMAL);
        expect(CapabilityTier.resolve(false, CapabilityTier.RootState.NOT_FOUND)
                == CapabilityTier.Tier.NORMAL);
        // Link source by tier: Drive without the module, Photos with it.
        expect(CapabilityTier.linkSource(CapabilityTier.Tier.NORMAL)
                == CapabilityTier.LinkSource.DRIVE);
        expect(CapabilityTier.linkSource(CapabilityTier.Tier.ROOT)
                == CapabilityTier.LinkSource.DRIVE);
        expect(CapabilityTier.linkSource(CapabilityTier.Tier.XPOSED)
                == CapabilityTier.LinkSource.PHOTOS);
        expect(!CapabilityTier.cameraButton(CapabilityTier.Tier.NORMAL));
        expect(!CapabilityTier.cameraButton(CapabilityTier.Tier.ROOT));
        expect(CapabilityTier.cameraButton(CapabilityTier.Tier.XPOSED));
        // Camera restart needs a verified grant, not mere presence.
        expect(CapabilityTier.canRestartCamera(CapabilityTier.RootState.GRANTED));
        expect(!CapabilityTier.canRestartCamera(CapabilityTier.RootState.PRESENT));
        expect(!CapabilityTier.canRestartCamera(CapabilityTier.RootState.DENIED));
        // Tile cycle: one video, then persistent, then stop.
        expect(CapabilityTier.tileNext(EventMode.OFF) == EventMode.ONE);
        expect(CapabilityTier.tileNext(EventMode.ONE) == EventMode.PERSISTENT);
        expect(CapabilityTier.tileNext(EventMode.PERSISTENT) == EventMode.OFF);
        // Explicit su check parsing: only a real uid 0 counts.
        expect(CapabilityTier.isRootId("uid=0(root) gid=0(root) groups=0(root)"));
        expect(!CapabilityTier.isRootId("uid=10234(u0_a234) gid=10234(u0_a234)"));
        expect(!CapabilityTier.isRootId(""));
        expect(!CapabilityTier.isRootId(null));
        expect(CapabilityTier.parseRootState("GRANTED") == CapabilityTier.RootState.GRANTED);
        expect(CapabilityTier.parseRootState("junk") == CapabilityTier.RootState.NOT_CHECKED);
        expect(CapabilityTier.parseRootState(null) == CapabilityTier.RootState.NOT_CHECKED);
        System.out.println("PASS: capability tiers");
    }
    private static void expect(boolean v) { if (!v) throw new AssertionError("capability tier"); }
}
