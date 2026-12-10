package com.oculus.jj.model;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.ElementDictionary;
import org.dcm4che3.data.Sequence;
import org.dcm4che3.data.VR;
import org.dcm4che3.util.TagUtils;

/**
 * DICOM PS3.18 Annex F (DICOM JSON Model) と dcm4che {@link Attributes} の相互変換ユーティリティ。
 */
public final class DicomJsonUtils {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ElementDictionary DICT = ElementDictionary.getStandardElementDictionary();

    private DicomJsonUtils() {
    }

    public static String toJsonArray(List<Attributes> items) throws IOException {
        List<Map<String, Object>> list = new ArrayList<>();
        if (items != null) {
            for (Attributes attrs : items) {
                if (attrs != null) {
                    list.add(toJsonMap(attrs));
                }
            }
        }
        return MAPPER.writeValueAsString(list);
    }

    public static String toJsonObject(Attributes attrs) throws IOException {
        return MAPPER.writeValueAsString(attrs != null ? toJsonMap(attrs) : java.util.Collections.emptyMap());
    }

    public static Map<String, Object> toJsonMap(Attributes attrs) {
        Map<String, Object> root = new LinkedHashMap<>();
        if (attrs == null) {
            return root;
        }
        int[] tags = attrs.tags();
        for (int tag : tags) {
            VR vr = attrs.getVR(tag);
            if (vr == null) {
                vr = DICT.vrOf(tag);
            }
            if (vr == null) {
                continue;
            }
            String key = TagUtils.toHexString(tag).toUpperCase();
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("vr", vr.name());

            if (vr == VR.SQ) {
                Sequence seq = attrs.getSequence(tag);
                if (seq != null && !seq.isEmpty()) {
                    List<Map<String, Object>> seqList = new ArrayList<>(seq.size());
                    for (Attributes item : seq) {
                        seqList.add(toJsonMap(item));
                    }
                    entry.put("Value", seqList);
                }
            } else if (vr == VR.PN) {
                String[] strings = attrs.getStrings(tag);
                if (strings != null && strings.length > 0) {
                    List<Map<String, Object>> pnList = new ArrayList<>(strings.length);
                    for (String s : strings) {
                        if (s != null && !s.isEmpty()) {
                            Map<String, Object> pn = new LinkedHashMap<>();
                            pn.put("Alphabetic", s);
                            pnList.add(pn);
                        }
                    }
                    if (!pnList.isEmpty()) {
                        entry.put("Value", pnList);
                    }
                }
            } else if (isBinaryVR(vr)) {
                // ピクセルデータ等の巨大バイナリはメタデータJSONには展開しない
                if (tag != org.dcm4che3.data.Tag.PixelData) {
                    try {
                        byte[] bytes = attrs.getBytes(tag);
                        if (bytes != null && bytes.length > 0 && bytes.length <= 65536) {
                            entry.put("InlineBinary", Base64.getEncoder().encodeToString(bytes));
                        }
                    } catch (IOException ignored) {
                    }
                }
            } else if (isNumericVR(vr)) {
                Object numericValues = extractNumericValues(attrs, tag, vr);
                if (numericValues != null) {
                    entry.put("Value", numericValues);
                }
            } else {
                String[] strings = attrs.getStrings(tag);
                if (strings != null && strings.length > 0) {
                    List<String> valList = new ArrayList<>(strings.length);
                    for (String s : strings) {
                        if (s != null) {
                            valList.add(s);
                        }
                    }
                    if (!valList.isEmpty()) {
                        entry.put("Value", valList);
                    }
                }
            }
            root.put(key, entry);
        }
        return root;
    }

    public static List<Attributes> fromJsonArray(String json) throws IOException {
        List<Attributes> result = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) {
            return result;
        }
        String trimmed = json.trim();
        if (trimmed.startsWith("{")) {
            Map<String, Object> single = MAPPER.readValue(trimmed, new TypeReference<Map<String, Object>>() {});
            result.add(fromJsonMap(single));
            return result;
        }
        List<Map<String, Object>> list = MAPPER.readValue(trimmed, new TypeReference<List<Map<String, Object>>>() {});
        if (list != null) {
            for (Map<String, Object> item : list) {
                result.add(fromJsonMap(item));
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public static Attributes fromJsonMap(Map<String, Object> map) {
        Attributes attrs = new Attributes();
        if (map == null) {
            return attrs;
        }
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String tagHex = entry.getKey();
            if (tagHex == null || tagHex.length() != 8 || !(entry.getValue() instanceof Map)) {
                continue;
            }
            int tag;
            try {
                tag = Integer.parseUnsignedInt(tagHex, 16);
            } catch (NumberFormatException ex) {
                continue;
            }
            Map<String, Object> elem = (Map<String, Object>) entry.getValue();
            String vrStr = elem.get("vr") != null ? String.valueOf(elem.get("vr")) : null;
            VR vr = vrStr != null ? parseVR(vrStr, tag) : DICT.vrOf(tag);
            if (vr == null) {
                vr = VR.LO;
            }

            Object inlineBin = elem.get("InlineBinary");
            if (inlineBin instanceof String && !((String) inlineBin).isEmpty()) {
                try {
                    attrs.setBytes(tag, vr, Base64.getDecoder().decode((String) inlineBin));
                } catch (IllegalArgumentException ignored) {
                }
                continue;
            }

            Object valueObj = elem.get("Value");
            if (!(valueObj instanceof List<?>) || ((List<?>) valueObj).isEmpty()) {
                attrs.setNull(tag, vr);
                continue;
            }
            List<?> values = (List<?>) valueObj;

            if (vr == VR.SQ) {
                Sequence seq = attrs.newSequence(tag, values.size());
                for (Object item : values) {
                    if (item instanceof Map<?, ?>) {
                        seq.add(fromJsonMap((Map<String, Object>) item));
                    }
                }
            } else if (vr == VR.PN) {
                List<String> names = new ArrayList<>(values.size());
                for (Object v : values) {
                    if (v instanceof Map<?, ?>) {
                        Map<?, ?> pnMap = (Map<?, ?>) v;
                        Object alpha = pnMap.get("Alphabetic");
                        Object ideo = pnMap.get("Ideographic");
                        Object phon = pnMap.get("Phonetic");
                        StringBuilder sb = new StringBuilder();
                        if (alpha != null) {
                            sb.append(alpha);
                        }
                        if (ideo != null || phon != null) {
                            sb.append('=').append(ideo != null ? ideo : "");
                            if (phon != null) {
                                sb.append('=').append(phon);
                            }
                        }
                        names.add(sb.toString());
                    } else if (v != null) {
                        names.add(String.valueOf(v));
                    }
                }
                attrs.setString(tag, vr, names.toArray(new String[0]));
            } else if (isNumericVR(vr)) {
                setNumericValues(attrs, tag, vr, values);
            } else {
                List<String> strs = new ArrayList<>(values.size());
                for (Object v : values) {
                    strs.add(v != null ? String.valueOf(v) : "");
                }
                attrs.setString(tag, vr, strs.toArray(new String[0]));
            }
        }
        return attrs;
    }

    private static VR parseVR(String vrStr, int tag) {
        try {
            return VR.valueOf(vrStr);
        } catch (IllegalArgumentException ex) {
            return DICT.vrOf(tag);
        }
    }

    private static boolean isBinaryVR(VR vr) {
        return vr == VR.OB || vr == VR.OW || vr == VR.OF || vr == VR.OD || vr == VR.OL || vr == VR.UN;
    }

    private static boolean isNumericVR(VR vr) {
        return vr == VR.IS || vr == VR.DS || vr == VR.US || vr == VR.SS
                || vr == VR.UL || vr == VR.SL || vr == VR.FL || vr == VR.FD;
    }

    private static Object extractNumericValues(Attributes attrs, int tag, VR vr) {
        if (vr == VR.IS || vr == VR.US || vr == VR.SS || vr == VR.UL || vr == VR.SL) {
            int[] ints = attrs.getInts(tag);
            if (ints == null || ints.length == 0) {
                return null;
            }
            if (vr == VR.IS) {
                List<Long> list = new ArrayList<>(ints.length);
                for (int v : ints) {
                    list.add((long) v);
                }
                return list;
            }
            List<Integer> list = new ArrayList<>(ints.length);
            for (int v : ints) {
                list.add(v);
            }
            return list;
        }
        double[] doubles = attrs.getDoubles(tag);
        if (doubles == null || doubles.length == 0) {
            return null;
        }
        List<Double> list = new ArrayList<>(doubles.length);
        for (double d : doubles) {
            list.add(d);
        }
        return list;
    }

    private static void setNumericValues(Attributes attrs, int tag, VR vr, List<?> values) {
        if (vr == VR.IS || vr == VR.DS) {
            List<String> strs = new ArrayList<>(values.size());
            for (Object v : values) {
                if (v != null) {
                    strs.add(String.valueOf(v));
                }
            }
            attrs.setString(tag, vr, strs.toArray(new String[0]));
            return;
        }
        if (vr == VR.FL || vr == VR.FD) {
            double[] arr = new double[values.size()];
            for (int i = 0; i < values.size(); i++) {
                Object v = values.get(i);
                arr[i] = v instanceof Number ? ((Number) v).doubleValue() : Double.parseDouble(String.valueOf(v));
            }
            attrs.setDouble(tag, vr, arr);
            return;
        }
        int[] arr = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            Object v = values.get(i);
            arr[i] = v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(String.valueOf(v));
        }
        attrs.setInt(tag, vr, arr);
    }
}
