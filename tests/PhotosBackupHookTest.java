package com.alroy.beatdrop;

import com.alroy.beatdrop.xposed.PhotosDexScanner;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Issue #93 slice 1: anchor resolution, dex scanning and event parsing.
 * Synthetic fixtures only; the dex builder below emits a minimal dex
 * (no map list, zero checksum) sufficient for our own scanner.
 */
public final class PhotosBackupHookTest {
    private static int assertions;
    private static void check(boolean value) {
        assertions++;
        if (!value) throw new AssertionError("assertion " + assertions);
    }

    public static void main(String[] args) throws Exception {
        eventParsing();
        resolverDirect();
        scannerAndResolver();
        System.out.println("PASS: " + assertions + " Photos backup hook assertions");
    }

    private static void eventParsing() {
        String text = "ItemUploadResultData(uploadAccountId=7, "
                + "dedupKey=DedupKey{dedupKeyString=abc123}, inLockedFolder=false, "
                + "isLocalPrivateMedia=true, mediaUploadResult=SECRET, uploadSource=BACKUP)";
        var event = PhotosBackupEvent.parse(text,
                "content://media/external/video/media/42", true);
        check(event.isPresent());
        check(event.get().dedupKey().equals("abc123"));
        check(!event.get().inLockedFolder() && event.get().localPrivateMedia());
        check(event.get().mediaKeyPresent());
        check(event.get().matchesClip("content://media/external/video/media/42"));
        check(!event.get().matchesClip("content://media/external/video/media/43"));
        check(!event.get().matchesClip(null));
        check(!event.get().logLine().contains("SECRET"));
        check(event.get().logLine().contains("dedupKey=abc123"));
        // Plain (unwrapped) dedup key and missing Uri are accepted.
        check(PhotosBackupEvent.parse(
                "ItemUploadResultData(uploadAccountId=1, dedupKey=xyz, inLockedFolder=true, "
                        + "isLocalPrivateMedia=false, mediaUploadResult=x, uploadSource=y)",
                null, false).map(e -> e.dedupKey().equals("xyz") && e.contentUri().isEmpty()
                        && e.inLockedFolder()).orElse(false));
        // Deviations fail closed.
        check(PhotosBackupEvent.parse(null, null, false).isEmpty());
        check(PhotosBackupEvent.parse("SomethingElse(dedupKey=x)", null, false).isEmpty());
        check(PhotosBackupEvent.parse(
                "ItemUploadResultData(uploadAccountId=1, dedupKey=, inLockedFolder=false, "
                        + "isLocalPrivateMedia=false, mediaUploadResult=x)", null, false).isEmpty());
        check(PhotosBackupEvent.parse(
                "ItemUploadResultData(uploadAccountId=1, dedupKey=x, inLockedFolder=maybe, "
                        + "isLocalPrivateMedia=false, mediaUploadResult=x)", null, false).isEmpty());
        check(PhotosBackupEvent.parse(
                "ItemUploadResultData(uploadAccountId=1, dedupKey=x, inLockedFolder=false, "
                        + "isLocalPrivateMedia=false)", null, false).isEmpty());
    }

    private static PhotosBackupResolver.DexClass cls(String name, boolean iface,
            List<String> interfaces, List<PhotosBackupResolver.DexField> fields,
            List<PhotosBackupResolver.DexMethod> methods, Set<String> owners) {
        return new PhotosBackupResolver.DexClass(name, iface, interfaces, fields, methods, owners);
    }

    private static PhotosBackupResolver.DexMethod method(String name, List<String> params,
            String ret, String... anchors) {
        return new PhotosBackupResolver.DexMethod(name, params, ret, Set.of(anchors));
    }

    private static List<PhotosBackupResolver.DexClass> fixture() {
        var classes = new ArrayList<PhotosBackupResolver.DexClass>();
        classes.add(cls("Ldedup;", false, List.of(),
                List.of(new PhotosBackupResolver.DexField("b", "Ljava/lang/String;")),
                List.of(method("toString", List.of(), "Ljava/lang/String;",
                        PhotosBackupResolver.ANCHOR_DEDUP_KEY)), Set.of()));
        classes.add(cls("Lmediakey;", false, List.of(), List.of(), List.of(), Set.of()));
        classes.add(cls("Lstate;", false, List.of(), List.of(), List.of(), Set.of()));
        classes.add(cls("Lupload;", false, List.of(),
                List.of(new PhotosBackupResolver.DexField("i", "Landroid/net/Uri;"),
                        new PhotosBackupResolver.DexField("l", "Lmediakey;")),
                List.of(), Set.of()));
        classes.add(cls("Lresult;", false, List.of(),
                List.of(new PhotosBackupResolver.DexField("b", "Ldedup;"),
                        new PhotosBackupResolver.DexField("e", "Lupload;")),
                List.of(method("toString", List.of(), "Ljava/lang/String;",
                        PhotosBackupResolver.ANCHOR_RESULT)), Set.of()));
        classes.add(cls("Llistener;", true, List.of(), List.of(),
                List.of(method("b", List.of("Lresult;"), "V")), Set.of()));
        classes.add(cls("Limpl;", false, List.of("Llistener;"), List.of(),
                List.of(method("b", List.of("Lresult;"), "V")), Set.of()));
        classes.add(cls("Lsession;", false, List.of(), List.of(),
                List.of(method("<clinit>", List.of(), "V",
                        PhotosBackupResolver.ANCHOR_SESSION)),
                Set.of("Llistener;")));
        classes.add(cls("Lproc;", false, List.of(), List.of(),
                List.of(method("<clinit>", List.of(), "V",
                        PhotosBackupResolver.ANCHOR_PROC_MGR)), Set.of()));
        classes.add(cls("Lstatus;", false, List.of(), List.of(),
                List.of(method("<clinit>", List.of(), "V",
                                PhotosBackupResolver.ANCHOR_STATUS_OPS),
                        method("k", List.of("I", "Ljava/lang/String;", "Z",
                                "Ljava/lang/String;", "J", "Lmediakey;"), "Lstate;")),
                Set.of()));
        return classes;
    }

    private static void resolverDirect() {
        // Photos 7.67: no dedup anchor, 5-param String-mediaKey writer,
        // session invokes status-ops (not listener), upload mediaKey String.
        var classes767 = new ArrayList<>(fixture());
        classes767.replaceAll(c -> switch (c.name()) {
            case "Ldedup;" -> cls("Ldedup;", false, List.of(),
                    List.of(new PhotosBackupResolver.DexField("a", "Ljava/lang/String;")),
                    List.of(), Set.of());
            case "Lsession;" -> cls("Lsession;", false, List.of(), List.of(),
                    List.of(method("<clinit>", List.of(), "V",
                            PhotosBackupResolver.ANCHOR_SESSION)), Set.of("Lstatus;"));
            case "Lstatus;" -> cls("Lstatus;", false, List.of(), List.of(),
                    List.of(method("<clinit>", List.of(), "V",
                            PhotosBackupResolver.ANCHOR_STATUS_OPS),
                            method("g", List.of("I", "Ljava/lang/String;", "Z",
                                    "Ljava/lang/String;", "Z"), "Lstate;")), Set.of());
            case "Lupload;" -> cls("Lupload;", false, List.of(),
                    List.of(new PhotosBackupResolver.DexField("i", "Landroid/net/Uri;"),
                            new PhotosBackupResolver.DexField("k", "Ljava/lang/String;")),
                    List.of(), Set.of());
            default -> c;
        });
        var resolved767 = PhotosBackupResolver.resolve(classes767);
        check(resolved767.isPresent());
        check(resolved767.get().dedupKeyClass().equals("Ldedup;"));
        check(resolved767.get().mediaKeyType().equals("Ljava/lang/String;"));
        var resolved = PhotosBackupResolver.resolve(fixture());
        check(resolved.isPresent());
        check(resolved.get().listenerClass().equals("Llistener;"));
        check(resolved.get().listenerMethod().equals("b"));
        check(resolved.get().mediaKeyType().equals("Lmediakey;"));
        check(resolved.get().uploadResultType().equals("Lupload;"));
        check(resolved.get().implementerClasses().equals(List.of("Limpl;")));

        // Ambiguous result anchor fails closed.
        var dup = fixture();
        dup.add(cls("Lresult2;", false, List.of(), List.of(),
                List.of(method("toString", List.of(), "Ljava/lang/String;",
                        PhotosBackupResolver.ANCHOR_RESULT)), Set.of()));
        check(PhotosBackupResolver.resolve(dup).isEmpty());

        // Missing caller cross-check fails closed.
        var noCaller = fixture();
        noCaller.replaceAll(c -> c.name().equals("Lsession;")
                ? cls(c.name(), false, List.of(), List.of(), c.methods(), Set.of()) : c);
        check(PhotosBackupResolver.resolve(noCaller).isEmpty());

        // Two candidate listeners fail closed.
        var twoListeners = fixture();
        twoListeners.add(cls("Llistener2;", true, List.of(), List.of(),
                List.of(method("b", List.of("Lresult;"), "V")), Set.of()));
        check(PhotosBackupResolver.resolve(twoListeners).isEmpty());

        // A second BackupSession-tagged class that does not call the
        // listener is tolerated (observed in Photos 8.4.0); two callers
        // would fail closed via the caller count.
        var extraSession = fixture();
        extraSession.add(cls("Lsession2;", false, List.of(), List.of(),
                List.of(method("<clinit>", List.of(), "V",
                        PhotosBackupResolver.ANCHOR_SESSION)), Set.of()));
        check(PhotosBackupResolver.resolve(extraSession).isPresent());

        // Missing sanity anchor fails closed.
        var noProc = fixture();
        noProc.removeIf(c -> c.name().equals("Lproc;"));
        check(PhotosBackupResolver.resolve(noProc).isEmpty());

        check(PhotosBackupResolver.resolve(List.of()).isEmpty());
        check(PhotosBackupResolver.resolve(null).isEmpty());
    }

    private static void scannerAndResolver() throws Exception {
        byte[] dex = new DexBuilder()
                .addClass("Ldedup;", 0x1, List.of(),
                        List.<String[]>of(new String[]{"b", "Ljava/lang/String;"}),
                        List.of(DexBuilder.method("toString", List.of(), "Ljava/lang/String;",
                                DexBuilder.constString(PhotosBackupResolver.ANCHOR_DEDUP_KEY),
                                DexBuilder.returnObject())))
                .addClass("Lmediakey;", 0x1, List.of(), List.of(), List.of())
                .addClass("Lstate;", 0x1, List.of(), List.of(), List.of())
                .addClass("Lupload;", 0x1, List.of(),
                        List.of(new String[]{"i", "Landroid/net/Uri;"},
                                new String[]{"l", "Lmediakey;"},
                                new String[]{"f", "Ljava/lang/String;"}),
                        List.of())
                .addClass("Lsrc;", 0x1, List.of(), List.of(), List.of())
                .addClass("Lresult;", 0x1, List.of(),
                        List.of(new String[]{"a", "I"}, new String[]{"b", "Ldedup;"},
                                new String[]{"c", "Z"}, new String[]{"d", "Z"},
                                new String[]{"e", "Lupload;"}, new String[]{"f", "Lsrc;"}),
                        List.of(DexBuilder.method("toString", List.of(), "Ljava/lang/String;",
                                DexBuilder.constString(PhotosBackupResolver.ANCHOR_RESULT),
                                DexBuilder.returnObject())))
                .addClass("Llistener;", 0x601, List.of(), List.of(),
                        List.of(DexBuilder.method("b", List.of("Lresult;"), "V")))
                .addClass("Limpl1;", 0x1, List.of("Llistener;"), List.of(),
                        List.of(DexBuilder.method("b", List.of("Lresult;"), "V",
                                DexBuilder.returnVoid())))
                .addClass("Limpl2;", 0x1, List.of("Llistener;"), List.of(),
                        List.of(DexBuilder.method("b", List.of("Lresult;"), "V",
                                DexBuilder.returnVoid())))
                .addClass("Lsession;", 0x1, List.of(), List.of(),
                        List.of(DexBuilder.method("<clinit>", List.of(), "V",
                                        DexBuilder.constString(PhotosBackupResolver.ANCHOR_SESSION),
                                        DexBuilder.returnVoid()),
                                DexBuilder.method("c", List.of(), "V",
                                        DexBuilder.invokeVirtual("Llistener;", "b",
                                                List.of("Lresult;"), "V"),
                                        DexBuilder.returnVoid())))
                .addClass("Lproc;", 0x1, List.of(), List.of(),
                        List.of(DexBuilder.method("<clinit>", List.of(), "V",
                                DexBuilder.constString(PhotosBackupResolver.ANCHOR_PROC_MGR),
                                DexBuilder.returnVoid())))
                .addClass("Lstatus;", 0x1, List.of(), List.of(),
                        List.of(DexBuilder.method("<clinit>", List.of(), "V",
                                        DexBuilder.constString(PhotosBackupResolver.ANCHOR_STATUS_OPS),
                                        DexBuilder.returnVoid()),
                                DexBuilder.method("k",
                                        List.of("I", "Ljava/lang/String;", "Z",
                                                "Ljava/lang/String;", "J", "Lmediakey;"),
                                        "Lstate;", DexBuilder.returnObject()),
                                DexBuilder.method("j",
                                        List.of("I", "Ljava/lang/String;", "Z",
                                                "Ljava/lang/String;"),
                                        "Lstate;", DexBuilder.returnObject())))
                .build();

        var scanned = PhotosDexScanner.scanDex(dex);
        check(scanned.size() == 12);
        var resolved = PhotosBackupResolver.resolve(scanned);
        check(resolved.isPresent());
        check(resolved.get().listenerClass().equals("Llistener;"));
        check(resolved.get().resultClass().equals("Lresult;"));
        check(resolved.get().mediaKeyType().equals("Lmediakey;"));
        check(resolved.get().implementerClasses().size() == 2);

        boolean threw = false;
        try {
            PhotosDexScanner.scanDex(new byte[]{1, 2, 3});
        } catch (IOException expected) {
            threw = true;
        }
        check(threw);
    }

    /** Minimal dex writer for scanner tests; synthetic fixtures only. */
    static final class DexBuilder {
        record Insn(int kind, String a, String b, List<String> params, String ret) {}
        record MethodSpec(String name, List<String> params, String ret, List<Insn> code) {}
        record ClassSpec(String name, int access, List<String> interfaces,
                List<String[]> fields, List<MethodSpec> methods) {}

        static Insn constString(String value) { return new Insn(0, value, null, null, null); }
        static Insn returnVoid() { return new Insn(1, null, null, null, null); }
        static Insn returnObject() { return new Insn(2, null, null, null, null); }
        static Insn invokeVirtual(String owner, String name, List<String> params, String ret) {
            return new Insn(3, owner, name, params, ret);
        }
        static MethodSpec method(String name, List<String> params, String ret, Insn... code) {
            return new MethodSpec(name, params, ret, code.length == 0 ? null : List.of(code));
        }

        private final List<ClassSpec> classes = new ArrayList<>();

        DexBuilder addClass(String name, int access, List<String> interfaces,
                List<String[]> fields, List<MethodSpec> methods) {
            classes.add(new ClassSpec(name, access, interfaces, fields, methods));
            return this;
        }

        byte[] build() throws IOException {
            Set<String> strings = new LinkedHashSet<>();
            Set<String> types = new LinkedHashSet<>();
            // proto key: return + params joined
            Map<String, String[]> protos = new LinkedHashMap<>();
            Map<String, String[]> fields = new LinkedHashMap<>();
            Map<String, Object[]> methods = new LinkedHashMap<>();
            for (ClassSpec c : classes) {
                types.add(c.name());
                types.addAll(c.interfaces());
                for (String[] f : c.fields()) {
                    types.add(f[1]);
                    strings.add(f[0]);
                    fields.put(c.name() + " " + f[0] + " " + f[1],
                            new String[]{c.name(), f[1], f[0]});
                }
                for (MethodSpec m : c.methods()) {
                    types.add(m.ret());
                    types.addAll(m.params());
                    strings.add(m.name());
                    String protoKey = protoKey(m.ret(), m.params());
                    protos.put(protoKey, new String[]{m.ret(), String.join(" ", m.params())});
                    methods.put(c.name() + " " + m.name() + " " + protoKey,
                            new Object[]{c.name(), m.name(), protoKey});
                    if (m.code() != null) {
                        for (Insn insn : m.code()) {
                            if (insn.kind() == 0) strings.add(insn.a());
                            if (insn.kind() == 3) {
                                types.add(insn.a());
                                types.add(insn.ret());
                                types.addAll(insn.params());
                                strings.add(insn.b());
                                String pk = protoKey(insn.ret(), insn.params());
                                protos.put(pk, new String[]{insn.ret(),
                                        String.join(" ", insn.params())});
                                methods.put(insn.a() + " " + insn.b() + " " + pk,
                                        new Object[]{insn.a(), insn.b(), pk});
                            }
                        }
                    }
                }
            }
            strings.addAll(types);
            for (String[] p : protos.values()) strings.add(shorty(p[0],
                    p[1].isEmpty() ? List.of() : List.of(p[1].split(" "))));
            List<String> stringList = new ArrayList<>(strings);
            stringList.sort(String::compareTo);
            Map<String, Integer> stringIndex = indexOf(stringList);
            List<String> typeList = new ArrayList<>(types);
            typeList.sort(Comparator.comparingInt(t -> stringIndex.get(t)));
            Map<String, Integer> typeIndex = indexOf(typeList);
            List<String> protoKeys = new ArrayList<>(protos.keySet());
            protoKeys.sort(Comparator.comparingInt(k -> typeIndex.get(protos.get(k)[0])));
            Map<String, Integer> protoIndex = indexOf(protoKeys);
            List<String> fieldKeys = new ArrayList<>(fields.keySet());
            fieldKeys.sort(Comparator
                    .comparingInt((String k) -> typeIndex.get(fields.get(k)[0]))
                    .thenComparingInt(k -> stringIndex.get(fields.get(k)[2])));
            Map<String, Integer> fieldIndex = indexOf(fieldKeys);
            List<String> methodKeys = new ArrayList<>(methods.keySet());
            methodKeys.sort(Comparator
                    .comparingInt((String k) -> typeIndex.get((String) methods.get(k)[0]))
                    .thenComparingInt(k -> stringIndex.get((String) methods.get(k)[1])));
            Map<String, Integer> methodIndex = indexOf(methodKeys);
            List<ClassSpec> classList = new ArrayList<>(classes);
            classList.sort(Comparator.comparingInt(c -> typeIndex.get(c.name())));

            int headerSize = 112;
            int stringIdsOff = headerSize;
            int typeIdsOff = stringIdsOff + 4 * stringList.size();
            int protoIdsOff = typeIdsOff + 4 * typeList.size();
            int fieldIdsOff = protoIdsOff + 12 * protoKeys.size();
            int methodIdsOff = fieldIdsOff + 8 * fieldKeys.size();
            int classDefsOff = methodIdsOff + 8 * methodKeys.size();
            int dataOff = classDefsOff + 32 * classList.size();

            // Data section built with placeholder offsets, then patched by
            // tracking positions relative to dataOff.
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            Map<String, Integer> stringDataOff = new LinkedHashMap<>();
            for (String s : stringList) {
                stringDataOff.put(s, dataOff + data.size());
                writeUleb(data, s.length());
                data.write(s.getBytes(StandardCharsets.UTF_8));
                data.write(0);
            }
            Map<String, Integer> typeListOff = new LinkedHashMap<>();
            for (String key : protoKeys) {
                String params = protos.get(key)[1];
                if (params.isEmpty()) continue;
                align4(data, dataOff);
                typeListOff.put(key, dataOff + data.size());
                List<String> ps = List.of(params.split(" "));
                writeU32(data, ps.size());
                for (String p : ps) writeU16(data, typeIndex.get(p));
                if (ps.size() % 2 == 1) writeU16(data, 0);
            }
            Map<String, Integer> interfaceListOff = new LinkedHashMap<>();
            for (ClassSpec c : classList) {
                if (c.interfaces().isEmpty()) continue;
                align4(data, dataOff);
                interfaceListOff.put(c.name(), dataOff + data.size());
                writeU32(data, c.interfaces().size());
                for (String i : c.interfaces()) writeU16(data, typeIndex.get(i));
                if (c.interfaces().size() % 2 == 1) writeU16(data, 0);
            }
            Map<String, Integer> codeOff = new LinkedHashMap<>();
            for (ClassSpec c : classList) {
                for (MethodSpec m : c.methods()) {
                    if (m.code() == null) continue;
                    align4(data, dataOff);
                    codeOff.put(c.name() + " " + m.name() + " " + protoKey(m.ret(), m.params()),
                            dataOff + data.size());
                    List<Integer> units = new ArrayList<>();
                    for (Insn insn : m.code()) {
                        switch (insn.kind()) {
                            case 0 -> {
                                units.add(0x1a);
                                units.add(stringIndex.get(insn.a()));
                            }
                            case 1 -> units.add(0x000e);
                            case 2 -> units.add(0x0011);
                            case 3 -> {
                                units.add(0x206e);
                                String pk = protoKey(insn.ret(), insn.params());
                                units.add(methodIndex.get(
                                        insn.a() + " " + insn.b() + " " + pk));
                                units.add(0x0010);
                            }
                            default -> throw new IllegalStateException();
                        }
                    }
                    writeU16(data, 4); writeU16(data, 2); writeU16(data, 2); writeU16(data, 0);
                    writeU32(data, 0);
                    writeU32(data, units.size());
                    for (int unit : units) writeU16(data, unit);
                }
            }
            Map<String, Integer> classDataOff = new LinkedHashMap<>();
            for (ClassSpec c : classList) {
                if (c.fields().isEmpty() && c.methods().isEmpty()) continue;
                classDataOff.put(c.name(), dataOff + data.size());
                List<Integer> fieldIdx = c.fields().stream()
                        .map(f -> fieldIndex.get(c.name() + " " + f[0] + " " + f[1]))
                        .sorted().toList();
                List<MethodSpec> direct = c.methods().stream()
                        .filter(m -> m.name().equals("<clinit>") || m.name().equals("<init>"))
                        .toList();
                List<MethodSpec> virtual = c.methods().stream()
                        .filter(m -> !direct.contains(m)).toList();
                writeUleb(data, 0);
                writeUleb(data, fieldIdx.size());
                writeUleb(data, direct.size());
                writeUleb(data, virtual.size());
                int prev = 0;
                for (int idx : fieldIdx) {
                    writeUleb(data, idx - prev);
                    writeUleb(data, 0x1);
                    prev = idx;
                }
                writeMethods(data, c, direct, methodIndex, codeOff);
                writeMethods(data, c, virtual, methodIndex, codeOff);
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write("dex\n035\0".getBytes(StandardCharsets.UTF_8));
            writeU32(out, 0);
            out.write(new byte[20]);
            writeU32(out, dataOff + data.size());
            writeU32(out, headerSize);
            writeU32(out, 0x12345678);
            writeU32(out, 0); writeU32(out, 0); writeU32(out, 0);
            writeU32(out, stringList.size()); writeU32(out, stringIdsOff);
            writeU32(out, typeList.size()); writeU32(out, typeIdsOff);
            writeU32(out, protoKeys.size()); writeU32(out, protoIdsOff);
            writeU32(out, fieldKeys.size()); writeU32(out, fieldIdsOff);
            writeU32(out, methodKeys.size()); writeU32(out, methodIdsOff);
            writeU32(out, classList.size()); writeU32(out, classDefsOff);
            writeU32(out, data.size()); writeU32(out, dataOff);
            for (String s : stringList) writeU32(out, stringDataOff.get(s));
            for (String t : typeList) writeU32(out, stringIndex.get(t));
            for (String key : protoKeys) {
                String[] p = protos.get(key);
                List<String> ps = p[1].isEmpty() ? List.of() : List.of(p[1].split(" "));
                writeU32(out, stringIndex.get(shorty(p[0], ps)));
                writeU32(out, typeIndex.get(p[0]));
                writeU32(out, typeListOff.getOrDefault(key, 0));
            }
            for (String key : fieldKeys) {
                String[] f = fields.get(key);
                writeU16(out, typeIndex.get(f[0]));
                writeU16(out, typeIndex.get(f[1]));
                writeU32(out, stringIndex.get(f[2]));
            }
            for (String key : methodKeys) {
                Object[] m = methods.get(key);
                writeU16(out, typeIndex.get((String) m[0]));
                writeU16(out, protoIndex.get((String) m[2]));
                writeU32(out, stringIndex.get((String) m[1]));
            }
            for (ClassSpec c : classList) {
                writeU32(out, typeIndex.get(c.name()));
                writeU32(out, c.access());
                writeU32(out, 0xffffffff);
                writeU32(out, interfaceListOff.getOrDefault(c.name(), 0));
                writeU32(out, 0xffffffff);
                writeU32(out, 0);
                writeU32(out, classDataOff.getOrDefault(c.name(), 0));
                writeU32(out, 0);
            }
            out.write(data.toByteArray());
            return out.toByteArray();
        }

        private static void writeMethods(ByteArrayOutputStream data, ClassSpec c,
                List<MethodSpec> specs, Map<String, Integer> methodIndex,
                Map<String, Integer> codeOff) throws IOException {
            List<MethodSpec> sorted = new ArrayList<>(specs);
            sorted.sort(Comparator.comparingInt(m -> methodIndex.get(
                    c.name() + " " + m.name() + " " + protoKey(m.ret(), m.params()))));
            int prev = 0;
            for (MethodSpec m : sorted) {
                String key = c.name() + " " + m.name() + " " + protoKey(m.ret(), m.params());
                int idx = methodIndex.get(key);
                writeUleb(data, idx - prev);
                writeUleb(data, 0x1);
                writeUleb(data, codeOff.getOrDefault(key, 0));
                prev = idx;
            }
        }

        private static String protoKey(String ret, List<String> params) {
            return ret + "(" + String.join(" ", params) + ")";
        }

        private static String shorty(String ret, List<String> params) {
            StringBuilder sb = new StringBuilder();
            sb.append(ret.startsWith("L") || ret.startsWith("[") ? 'L' : ret.charAt(0));
            for (String p : params) {
                sb.append(p.startsWith("L") || p.startsWith("[") ? 'L' : p.charAt(0));
            }
            return sb.toString();
        }

        private static Map<String, Integer> indexOf(List<String> list) {
            Map<String, Integer> map = new LinkedHashMap<>();
            for (int i = 0; i < list.size(); i++) map.put(list.get(i), i);
            return map;
        }

        private static void align4(ByteArrayOutputStream data, int dataOff) {
            while ((dataOff + data.size()) % 4 != 0) data.write(0);
        }

        private static void writeU16(ByteArrayOutputStream out, int v) {
            out.write(v & 0xff);
            out.write((v >>> 8) & 0xff);
        }

        private static void writeU32(ByteArrayOutputStream out, int v) {
            out.write(v & 0xff);
            out.write((v >>> 8) & 0xff);
            out.write((v >>> 16) & 0xff);
            out.write((v >>> 24) & 0xff);
        }

        private static void writeUleb(ByteArrayOutputStream out, int v) {
            int value = v;
            do {
                int b = value & 0x7f;
                value >>>= 7;
                if (value != 0) b |= 0x80;
                out.write(b);
            } while (value != 0);
        }
    }
}
