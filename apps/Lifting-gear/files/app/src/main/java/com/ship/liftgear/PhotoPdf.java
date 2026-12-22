package com.ship.liftgear;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Photo sheets for the ship folder: one item = one A4 page (more photos = more pages). JPEGs go in as they are, written straight to the file. */
final class PhotoPdf {
    static final class Img {
        final byte[] jpg; final int w, h;
        Img(byte[] jpg, int w, int h) { this.jpg = jpg; this.w = w; this.h = h; }
    }

    static final int PER_PAGE = 6;
    /** Left margin 20 mm: room for the punched holes. */
    static final float PW = 595.28f, PH = 841.89f, L = 56.7f, R = 28.35f, T = 28.35f, B = 42f, TW = PW - L - R, GAP = 8f;

    static final int[] W_REG = {278,278,355,556,556,889,667,221,333,333,389,584,278,333,278,278,556,556,556,556,556,556,556,556,556,556,278,278,584,584,584,556,1015,667,667,722,722,667,611,778,722,278,500,667,556,833,722,778,667,778,722,667,611,722,667,944,667,667,611,278,278,278,469,556,222,556,556,500,556,556,278,556,556,222,222,500,222,833,556,556,556,556,333,500,278,556,500,722,500,500,500,334,260,334,584};
    static final int[] W_BOLD = {278,333,474,556,556,889,722,278,333,333,389,584,278,333,278,278,556,556,556,556,556,556,556,556,556,556,333,333,584,584,584,611,975,722,722,722,722,667,611,778,722,278,556,722,611,833,722,778,667,778,722,667,611,722,667,944,667,667,611,333,278,333,584,556,278,556,611,556,611,556,333,611,611,278,278,556,278,889,611,611,611,611,389,556,333,611,556,778,556,556,500,389,280,389,584};

    static int winAnsi(char ch) {
        if (ch >= 32 && ch <= 126) return ch;
        switch (ch) {
            case '–': return 0x96; case '—': return 0x97; case '‘': return 0x91; case '’': return 0x92;
            case '“': return 0x93; case '”': return 0x94; case '•': return 0x95; case '…': return 0x85; case '€': return 0x80;
            default: return (ch >= 160 && ch <= 255) ? ch : '?';
        }
    }

    static float textW(String t, boolean bold, float size) {
        float w = 0;
        for (char ch : t.toCharArray()) {
            int c = winAnsi(ch);
            int cw = (c >= 32 && c <= 126) ? (bold ? W_BOLD : W_REG)[c - 32] : (c == 0x97 || c == 0x85 ? 1000 : 556);
            w += cw;
        }
        return w * size / 1000f;
    }

    static List<String> wrap(String text, boolean bold, float size, float maxW) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.trim().split("\\s+")) {
            String tryS = cur.length() == 0 ? word : cur + " " + word;
            if (textW(tryS, bold, size) <= maxW || cur.length() == 0) {
                cur.setLength(0); cur.append(tryS);
                while (textW(cur.toString(), bold, size) > maxW && cur.length() > 1) {
                    int k = cur.length() - 1;
                    while (k > 1 && textW(cur.substring(0, k), bold, size) > maxW) k--;
                    lines.add(cur.substring(0, k));
                    cur.delete(0, k);
                }
            } else {
                lines.add(cur.toString());
                cur.setLength(0); cur.append(word);
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        if (lines.isEmpty()) lines.add("");
        return lines;
    }

    final OutputStream out;
    long n = 0;
    final Map<Integer, Long> offs = new HashMap<>();
    final List<Integer> pages = new ArrayList<>();
    int next = 5;
    ByteArrayOutputStream cs;

    PhotoPdf(OutputStream o) throws IOException { out = o; raw("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n"); }

    void raw(byte[] b) throws IOException { out.write(b, 0, b.length); n += b.length; }
    void raw(String s) throws IOException { raw(s.getBytes(StandardCharsets.ISO_8859_1)); }
    void begin(int k) throws IOException { offs.put(k, n); raw(k + " 0 obj\n"); }
    void end() throws IOException { raw("\nendobj\n"); }
    static String f(float v) { return String.format(Locale.US, "%.2f", v); }
    void c(String s) { byte[] b = s.getBytes(StandardCharsets.ISO_8859_1); cs.write(b, 0, b.length); }

    void text(float x, float yTop, String t, boolean bold, float size) {
        c("BT /" + (bold ? "F2 " : "F1 ") + f(size) + " Tf " + f(x) + " " + f(PH - yTop) + " Td (");
        for (char ch : t.toCharArray()) {
            int b = winAnsi(ch);
            if (b == '(' || b == ')' || b == '\\') cs.write('\\');
            cs.write(b);
        }
        c(") Tj ET\n");
    }

    void line(float x1, float x2, float yTop, float w) { c(f(w) + " w " + f(x1) + " " + f(PH - yTop) + " m " + f(x2) + " " + f(PH - yTop) + " l S\n"); }

    int image(Img im) throws IOException {
        int k = next++;
        begin(k);
        raw("<< /Type /XObject /Subtype /Image /Width " + im.w + " /Height " + im.h + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + im.jpg.length + " >>\nstream\n");
        raw(im.jpg);
        raw("\nendstream");
        end();
        return k;
    }

    /** One page: heading, data of the item, up to PER_PAGE photos as large as they fit. */
    void page(String vessel, String form, String tag, String type, List<String[]> rows, List<Img> imgs, String foot) throws IOException {
        cs = new ByteArrayOutputStream();
        float y = T + 9;
        text(L, y, vessel, true, 10);
        text(PW - R - textW(form, false, 9), y, form, false, 9);
        y += 6; line(L, PW - R, y, 1f);
        for (String s : wrap(tag, true, 24, TW)) { y += 27; text(L, y, s, true, 24); }
        y += 17; text(L, y, type, false, 12);
        y += 9;
        final float KW = 150, FS = 10, LH = 13;
        for (String[] r : rows) {
            List<String> ks = wrap(r[0], false, 9, KW - 8), vs = wrap(r[1], true, FS, TW - KW);
            line(L, PW - R, y, 0.3f);
            for (int i = 0; i < ks.size(); i++) text(L, y + 11 + i * LH, ks.get(i), false, 9);
            for (int i = 0; i < vs.size(); i++) text(L + KW, y + 11 + i * LH, vs.get(i), true, FS);
            y += Math.max(ks.size(), vs.size()) * LH + 3;
        }
        line(L, PW - R, y, 0.3f);
        y += 10;
        float ah = PH - B - y;
        // the grid that gives the photos the largest total area
        int cnt = imgs.size(), bc = 1; float best = -1;
        for (int k = 1; k <= Math.min(3, cnt); k++) {
            int rw = (cnt + k - 1) / k; float cw = (TW - GAP * (k - 1)) / k, ch = (ah - GAP * (rw - 1)) / rw, a = 0;
            for (Img im : imgs) { float s = Math.min(cw / im.w, ch / im.h); a += s * s * im.w * im.h; }
            if (a > best) { best = a; bc = k; }
        }
        int rw = Math.max(1, (cnt + bc - 1) / bc);
        float cw = (TW - GAP * (bc - 1)) / bc, ch = (ah - GAP * (rw - 1)) / rw;
        StringBuilder xo = new StringBuilder();
        for (int i = 0; i < cnt; i++) {
            Img im = imgs.get(i);
            int row = i / bc, inRow = Math.min(bc, cnt - row * bc);
            float s = Math.min(cw / im.w, ch / im.h), w = im.w * s, h = im.h * s;
            float x0 = L + (TW - inRow * cw - (inRow - 1) * GAP) / 2 + (i % bc) * (cw + GAP);
            float x = x0 + (cw - w) / 2, yt = y + row * (ch + GAP) + (rw == 1 ? 0 : (ch - h) / 2);
            int k = image(im);
            c("q " + f(w) + " 0 0 " + f(h) + " " + f(x) + " " + f(PH - yt - h) + " cm /Im" + k + " Do Q\n");
            xo.append("/Im").append(k).append(' ').append(k).append(" 0 R ");
        }
        text(L, PH - 24, foot, false, 8);
        byte[] content = cs.toByteArray();
        int cn = next++;
        begin(cn); raw("<< /Length " + content.length + " >>\nstream\n"); raw(content); raw("\nendstream"); end();
        int pn = next++;
        begin(pn);
        raw("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595.28 841.89] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> /XObject << " + xo + ">> >> /Contents " + cn + " 0 R >>");
        end();
        pages.add(pn);
        cs = null;
    }

    void close() throws IOException {
        begin(1); raw("<< /Type /Catalog /Pages 2 0 R >>"); end();
        StringBuilder kids = new StringBuilder();
        for (int pn : pages) kids.append(pn).append(" 0 R ");
        begin(2); raw("<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>"); end();
        begin(3); raw("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"); end();
        begin(4); raw("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>"); end();
        long xref = n;
        StringBuilder x = new StringBuilder("xref\n0 " + next + "\n0000000000 65535 f \n");
        for (int i = 1; i < next; i++) x.append(String.format(Locale.US, "%010d 00000 n \n", offs.get(i)));
        x.append("trailer\n<< /Size ").append(next).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        raw(x.toString());
        out.flush();
    }
}
