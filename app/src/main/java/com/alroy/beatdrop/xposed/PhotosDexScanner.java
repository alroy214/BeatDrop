package com.alroy.beatdrop.xposed;

import com.alroy.beatdrop.PhotosBackupResolver;
import com.alroy.beatdrop.PhotosLinkResolver;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Minimal in-process dex scanner for issue #93 slice 1.
 *
 * <p>DexKit is not a dependency and adding it would put a native library
 * into every build, including the store build that must stay clean of
 * Xposed machinery. Instead this scanner reads the Photos APK's own dex
 * files (the app can always read its own APK) and extracts only what
 * {@link PhotosBackupResolver} needs: class/interface/field/method
 * descriptors, which methods reference the stable anchor strings, and -
 * only for the {@code BackupSession} class - which classes it invokes.
 * String decoding is limited to type descriptors, member names and
 * anchor-length candidates, so the scan stays cheap enough to run on a
 * background thread inside the Photos process.
 *
 * <p>Pure Java (no Android APIs) so the fast gate can test it against a
 * synthetic dex fixture.
 */
public final class PhotosDexScanner {
    private PhotosDexScanner() {}

    /** Scan every {@code classes*.dex} in the given APK files. */
    public static List<PhotosBackupResolver.DexClass> scanApks(List<File> apks)
            throws IOException {
        List<PhotosBackupResolver.DexClass> all = new ArrayList<>();
        for (File apk : apks) {
            try (ZipFile zip = new ZipFile(apk)) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (name.startsWith("classes") && name.endsWith(".dex")
                            && !name.contains("/")) {
                        try (InputStream in = zip.getInputStream(entry)) {
                            all.addAll(scanDex(readAll(in)));
                        }
                    }
                }
            }
        }
        return all;
    }


    /** Manual read loop: InputStream.readAllBytes needs API 33, minSdk is lower. */
    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        return out.toByteArray();
    }

    /** Parse one dex file into resolver descriptors. Malformed input throws. */
    public static List<PhotosBackupResolver.DexClass> scanDex(byte[] d) throws IOException {
        Dex dex = new Dex(d);
        List<PhotosBackupResolver.DexClass> out = new ArrayList<>(dex.classCount);
        for (int i = 0; i < dex.classCount; i++) {
            out.add(dex.readClass(i));
        }
        return out;
    }

    private static final int[] INSN_LEN = new int[256];
    static {
        java.util.Arrays.fill(INSN_LEN, 1);
        int[] two = {0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c, 0x1f,
                0x20, 0x22, 0x23, 0x29, 0xfe, 0xff};
        for (int op : two) INSN_LEN[op] = 2;
        for (int op = 0x2d; op < 0x6e; op++) INSN_LEN[op] = 2;
        for (int op = 0x90; op < 0xb0; op++) INSN_LEN[op] = 2;
        for (int op = 0xd0; op < 0xe3; op++) INSN_LEN[op] = 2;
        int[] three = {0x03, 0x06, 0x09, 0x14, 0x17, 0x1b, 0x24, 0x25, 0x26,
                0x2a, 0x2b, 0x2c, 0x6e, 0x6f, 0x70, 0x71, 0x72,
                0x74, 0x75, 0x76, 0x77, 0x78, 0xfc, 0xfd};
        for (int op : three) INSN_LEN[op] = 3;
        INSN_LEN[0x18] = 5;
        INSN_LEN[0xfa] = 4;
        INSN_LEN[0xfb] = 4;
    }

    private static final class Dex {
        private final byte[] d;
        private final int stringCount, stringOff, typeCount, typeOff;
        private final int protoCount, protoOff, fieldCount, fieldOff;
        private final int methodCount, methodOff, classCount, classOff;
        private final String[] types;
        private final Map<Integer, String> anchorByStringIndex = new HashMap<>();
        private final Map<Integer, String> stringCache = new HashMap<>();

        Dex(byte[] d) throws IOException {
            this.d = d;
            if (d.length < 112 || d[0] != 'd' || d[1] != 'e' || d[2] != 'x') {
                throw new IOException("not a dex file");
            }
            stringCount = u32(56); stringOff = u32(60);
            typeCount = u32(64); typeOff = u32(68);
            protoCount = u32(72); protoOff = u32(76);
            fieldCount = u32(80); fieldOff = u32(84);
            methodCount = u32(88); methodOff = u32(92);
            classCount = u32(96); classOff = u32(100);
            types = new String[typeCount];
            for (int i = 0; i < typeCount; i++) {
                types[i] = string(u32(typeOff + 4 * i));
            }
            // Index anchor strings once; code scanning then compares ints.
            Set<String> anchors = new HashSet<>(PhotosBackupResolver.ANCHORS);
            anchors.addAll(PhotosLinkResolver.ANCHORS);
            Set<Integer> anchorLengths = new HashSet<>();
            for (String anchor : anchors) anchorLengths.add(anchor.length());
            for (int i = 0; i < stringCount; i++) {
                int off = u32(stringOff + 4 * i);
                int[] lenAndPos = uleb(off);
                if (!anchorLengths.contains(lenAndPos[0])) continue;
                String value = decodeStringData(lenAndPos[1]);
                if (anchors.contains(value)) {
                    anchorByStringIndex.put(i, value);
                }
            }
        }

        PhotosBackupResolver.DexClass readClass(int index) throws IOException {
            int base = classOff + 32 * index;
            String name = types[u32(base)];
            int access = u32(base + 4);
            int interfacesOff = u32(base + 12);
            int dataOff = u32(base + 24);
            List<String> interfaces = new ArrayList<>();
            if (interfacesOff != 0) {
                int n = u32(interfacesOff);
                for (int i = 0; i < n; i++) interfaces.add(types[u16(interfacesOff + 4 + 2 * i)]);
            }
            List<PhotosBackupResolver.DexField> fields = new ArrayList<>();
            List<RawMethod> rawMethods = new ArrayList<>();
            if (dataOff != 0) {
                int[] pos = {dataOff};
                int staticFields = uleb(pos), instanceFields = uleb(pos);
                int directMethods = uleb(pos), virtualMethods = uleb(pos);
                int fieldIndex = 0;
                for (int i = 0; i < staticFields; i++) {
                    fieldIndex += uleb(pos); uleb(pos);
                    fields.add(field(fieldIndex));
                }
                fieldIndex = 0;
                for (int i = 0; i < instanceFields; i++) {
                    fieldIndex += uleb(pos); uleb(pos);
                    fields.add(field(fieldIndex));
                }
                int methodIndex = 0;
                for (int i = 0; i < directMethods; i++) {
                    methodIndex += uleb(pos); uleb(pos);
                    rawMethods.add(new RawMethod(methodIndex, uleb(pos)));
                }
                methodIndex = 0;
                for (int i = 0; i < virtualMethods; i++) {
                    methodIndex += uleb(pos); uleb(pos);
                    rawMethods.add(new RawMethod(methodIndex, uleb(pos)));
                }
            }
            List<PhotosBackupResolver.DexMethod> methods = new ArrayList<>(rawMethods.size());
            boolean isSession = false;
            for (RawMethod raw : rawMethods) {
                PhotosBackupResolver.DexMethod method = method(raw);
                methods.add(method);
                if (method.name().equals("<clinit>")
                        && method.anchorRefs().contains(PhotosBackupResolver.ANCHOR_SESSION)) {
                    isSession = true;
                }
            }
            // Invoke owners are only needed for the BackupSession caller
            // cross-check; collecting them for every class would waste heap
            // inside the Photos process.
            Set<String> invokeOwners = Set.of();
            if (isSession) {
                invokeOwners = new HashSet<>();
                for (RawMethod raw : rawMethods) collectInvokeOwners(raw.codeOff, invokeOwners);
            }
            return new PhotosBackupResolver.DexClass(name, (access & 0x0200) != 0,
                    List.copyOf(interfaces), List.copyOf(fields), List.copyOf(methods),
                    invokeOwners);
        }

        private record RawMethod(int methodIndex, int codeOff) {}

        private PhotosBackupResolver.DexField field(int index) {
            int base = fieldOff + 8 * index;
            return new PhotosBackupResolver.DexField(string(u32(base + 4)), types[u16(base + 2)]);
        }

        private PhotosBackupResolver.DexMethod method(RawMethod raw) {
            int base = methodOff + 8 * raw.methodIndex;
            int protoIndex = u16(base + 2);
            String name = string(u32(base + 4));
            int protoBase = protoOff + 12 * protoIndex;
            String returnType = types[u32(protoBase + 4)];
            int paramsOff = u32(protoBase + 8);
            List<String> params = new ArrayList<>();
            if (paramsOff != 0) {
                int n = u32(paramsOff);
                for (int i = 0; i < n; i++) params.add(types[u16(paramsOff + 4 + 2 * i)]);
            }
            Set<String> anchorRefs = Set.of();
            if (raw.codeOff != 0 && !anchorByStringIndex.isEmpty()) {
                anchorRefs = new HashSet<>();
                scanCode(raw.codeOff, anchorRefs, null);
                if (anchorRefs.isEmpty()) anchorRefs = Set.of();
            }
            return new PhotosBackupResolver.DexMethod(name, List.copyOf(params),
                    returnType, anchorRefs);
        }

        private void collectInvokeOwners(int codeOff, Set<String> owners) {
            if (codeOff != 0) scanCode(codeOff, null, owners);
        }

        private void scanCode(int codeOff, Set<String> anchorRefs, Set<String> invokeOwners) {
            if (codeOff < 0 || codeOff + 16 > d.length) return;
            int insnsSize = u32(codeOff + 12);
            if (insnsSize < 0 || codeOff + 16 + 2L * insnsSize > d.length) return;
            int pc = 0;
            while (pc < insnsSize) {
                int unit = u16(codeOff + 16 + 2 * pc);
                int op = unit & 0xff;
                int hi = unit >>> 8;
                if (op == 0x00 && hi >= 1 && hi <= 3 && pc + 1 < insnsSize) {
                    int size = u16(codeOff + 16 + 2 * (pc + 1));
                    if (hi == 1) { pc += 4 + 2 * size; continue; }
                    if (hi == 2) { pc += 2 + 4 * size; continue; }
                    int width = size;
                    int count = u32(codeOff + 16 + 2 * (pc + 2));
                    pc += 4 + (count * width + 1) / 2;
                    continue;
                }
                if (anchorRefs != null && op == 0x1a && pc + 1 < insnsSize) {
                    String anchor = anchorByStringIndex.get(u16(codeOff + 16 + 2 * (pc + 1)));
                    if (anchor != null) anchorRefs.add(anchor);
                } else if (anchorRefs != null && op == 0x1b && pc + 2 < insnsSize) {
                    int idx = u16(codeOff + 16 + 2 * (pc + 1))
                            | (u16(codeOff + 16 + 2 * (pc + 2)) << 16);
                    String anchor = anchorByStringIndex.get(idx);
                    if (anchor != null) anchorRefs.add(anchor);
                } else if (invokeOwners != null && pc + 1 < insnsSize
                        && ((op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78))) {
                    int methodIndex = u16(codeOff + 16 + 2 * (pc + 1));
                    if (methodIndex < methodCount) {
                        int ownerType = u16(methodOff + 8 * methodIndex);
                        if (ownerType < typeCount) invokeOwners.add(types[ownerType]);
                    }
                }
                pc += INSN_LEN[op];
            }
        }

        private String string(int index) {
            return stringCache.computeIfAbsent(index, i -> {
                int off = u32(stringOff + 4 * i);
                return decodeStringData(uleb(off)[1]);
            });
        }

        private String decodeStringData(int pos) {
            int end = pos;
            while (end < d.length && d[end] != 0) end++;
            // Anchors and descriptors are ASCII; MUTF-8 differences only
            // affect characters we never match on.
            return new String(d, pos, end - pos, StandardCharsets.UTF_8);
        }

        private int u16(int off) {
            return (d[off] & 0xff) | ((d[off + 1] & 0xff) << 8);
        }

        private int u32(int off) {
            return (d[off] & 0xff) | ((d[off + 1] & 0xff) << 8)
                    | ((d[off + 2] & 0xff) << 16) | ((d[off + 3] & 0xff) << 24);
        }

        private int[] uleb(int off) {
            int result = 0, shift = 0, pos = off;
            while (true) {
                int b = d[pos++] & 0xff;
                result |= (b & 0x7f) << shift;
                shift += 7;
                if ((b & 0x80) == 0) return new int[]{result, pos};
            }
        }

        private int uleb(int[] pos) {
            int[] r = uleb(pos[0]);
            pos[0] = r[1];
            return r[0];
        }
    }
}
