package com.otgprint.m4030;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 최소한의 IPP/1.1~2.0 클라이언트 (RFC 8010).
 * HTTP/1.1 위에 application/ipp 를 실어 보내며, 전송 계층(USB 또는 TCP)은 Transport 로 추상화.
 */
public class IppClient {

    /** 바이트를 주고받는 통로 (IPP-over-USB 의 bulk OUT/IN, 시험용 TCP 소켓 등) */
    public interface Transport {
        void write(byte[] b, int off, int len) throws IOException;
        /** 최대 len 바이트를 읽음. 시간 초과면 0, 끝이면 -1 */
        int read(byte[] b, int off, int len, int timeoutMs) throws IOException;
    }

    /** 문서 본문을 흘려보내는 쪽 (청크 단위로 USB 에 바로 씀) */
    public interface Body {
        void writeTo(Sink out) throws IOException;
    }

    public interface Sink {
        void write(byte[] b, int off, int len) throws IOException;
    }

    public static final int OP_PRINT_JOB = 0x0002, OP_CANCEL_JOB = 0x0008, OP_GET_PRINTER_ATTRIBUTES = 0x000B;

    // 값 태그
    static final int T_INTEGER = 0x21, T_BOOLEAN = 0x22, T_ENUM = 0x23, T_RESOLUTION = 0x32, T_RANGE = 0x33,
            T_TEXT = 0x41, T_NAME = 0x42, T_KEYWORD = 0x44, T_URI = 0x45, T_CHARSET = 0x47,
            T_LANGUAGE = 0x48, T_MIME = 0x49;

    private final Transport io;
    private final String host;
    private final String path;
    private int requestId = 1;

    public IppClient(Transport io, String host, String path) {
        this.io = io;
        this.host = host;
        this.path = path;
    }

    public String printerUri() { return "ipp://" + host + path; }

    // ---------------- 요청 만들기 ----------------

    /** IPP 메시지 작성기 */
    public static final class Msg {
        private final ByteArrayOutputStream b = new ByteArrayOutputStream();

        Msg(int op, int reqId) {
            b.write(2); b.write(0);                     // IPP 2.0
            short16(op);
            int32(reqId);
        }

        void short16(int v) { b.write((v >> 8) & 0xFF); b.write(v & 0xFF); }
        void int32(int v) { short16(v >>> 16); short16(v & 0xFFFF); }

        public Msg group(int tag) { b.write(tag); return this; }

        public Msg str(int tag, String name, String value) {
            b.write(tag);
            byte[] n = name.getBytes(StandardCharsets.UTF_8), v = value.getBytes(StandardCharsets.UTF_8);
            short16(n.length); b.write(n, 0, n.length);
            short16(v.length); b.write(v, 0, v.length);
            return this;
        }

        /** 같은 이름의 값을 여러 개 (1setOf) */
        public Msg strs(int tag, String name, String... values) {
            for (int i = 0; i < values.length; i++) {
                b.write(tag);
                byte[] n = (i == 0 ? name : "").getBytes(StandardCharsets.UTF_8);
                byte[] v = values[i].getBytes(StandardCharsets.UTF_8);
                short16(n.length); b.write(n, 0, n.length);
                short16(v.length); b.write(v, 0, v.length);
            }
            return this;
        }

        public Msg integer(int tag, String name, int value) {
            b.write(tag);
            byte[] n = name.getBytes(StandardCharsets.UTF_8);
            short16(n.length); b.write(n, 0, n.length);
            short16(4); int32(value);
            return this;
        }

        public byte[] bytes() { return b.toByteArray(); }
    }

    public Msg request(int op) {
        Msg m = new Msg(op, requestId++);
        m.group(0x01)
                .str(T_CHARSET, "attributes-charset", "utf-8")
                .str(T_LANGUAGE, "attributes-natural-language", "en")
                .str(T_URI, "printer-uri", printerUri());
        return m;
    }

    // ---------------- 응답 ----------------

    public static final class Response {
        public int httpStatus, status, requestId;
        /** 이름 → 값 목록 (문자열 / Integer / int[]{x,y,단위} / Boolean) */
        public final Map<String, List<Object>> attrs = new LinkedHashMap<>();

        public boolean ok() { return httpStatus == 200 && status >= 0 && status < 0x0100; }

        public List<Object> get(String name) {
            List<Object> l = attrs.get(name);
            return l == null ? new ArrayList<>() : l;
        }

        public String first(String name) {
            List<Object> l = get(name);
            return l.isEmpty() ? "" : String.valueOf(l.get(0));
        }

        public boolean has(String name, String value) {
            for (Object o : get(name)) if (value.equalsIgnoreCase(String.valueOf(o))) return true;
            return false;
        }

        public int firstInt(String name, int def) {
            for (Object o : get(name)) if (o instanceof Integer) return (Integer) o;
            return def;
        }
    }

    static Response parse(byte[] d) throws IOException {
        Response r = new Response();
        if (d.length < 8) throw new IOException("IPP 응답이 너무 짧아요");
        r.status = ((d[2] & 0xFF) << 8) | (d[3] & 0xFF);
        r.requestId = ((d[4] & 0xFF) << 24) | ((d[5] & 0xFF) << 16) | ((d[6] & 0xFF) << 8) | (d[7] & 0xFF);
        int i = 8;
        String last = null;
        while (i < d.length) {
            int tag = d[i++] & 0xFF;
            if (tag == 0x03) break;                    // end-of-attributes
            if (tag < 0x10) { last = null; continue; } // 그룹 구분자
            if (i + 2 > d.length) break;
            int nl = ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF); i += 2;
            String name = new String(d, i, nl, StandardCharsets.UTF_8); i += nl;
            int vl = ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF); i += 2;
            Object val;
            if ((tag == T_INTEGER || tag == T_ENUM) && vl == 4) {
                val = ((d[i] & 0xFF) << 24) | ((d[i + 1] & 0xFF) << 16) | ((d[i + 2] & 0xFF) << 8) | (d[i + 3] & 0xFF);
            } else if (tag == T_BOOLEAN && vl == 1) {
                val = d[i] != 0;
            } else if (tag == T_RESOLUTION && vl == 9) {
                int x = ((d[i] & 0xFF) << 24) | ((d[i + 1] & 0xFF) << 16) | ((d[i + 2] & 0xFF) << 8) | (d[i + 3] & 0xFF);
                int y = ((d[i + 4] & 0xFF) << 24) | ((d[i + 5] & 0xFF) << 16) | ((d[i + 6] & 0xFF) << 8) | (d[i + 7] & 0xFF);
                val = new int[]{x, y, d[i + 8]};
            } else if (tag == 0x34 || tag == 0x37) {   // 컬렉션 시작/끝: 무시
                val = null;
            } else {
                val = new String(d, i, vl, StandardCharsets.UTF_8);
            }
            i += vl;
            if (name.isEmpty()) name = last;           // 1setOf 의 추가 값
            else last = name;
            if (name != null && val != null) {
                List<Object> l = r.attrs.get(name);
                if (l == null) { l = new ArrayList<>(); r.attrs.put(name, l); }
                l.add(val);
            }
        }
        return r;
    }

    // ---------------- HTTP 주고받기 ----------------

    /** IPP 요청 + (있으면) 문서 본문을 chunked 로 보내고 응답을 받음 */
    public Response send(byte[] ipp, Body body) throws IOException {
        String head = "POST " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Content-Type: application/ipp\r\n"
                + "Transfer-Encoding: chunked\r\n"
                + "User-Agent: OTGPrint\r\n\r\n";
        byte[] h = head.getBytes(StandardCharsets.US_ASCII);
        io.write(h, 0, h.length);
        final Chunked ch = new Chunked();
        ch.write(ipp, 0, ipp.length);
        if (body != null) body.writeTo(ch);
        ch.finish();
        return readResponse();
    }

    /** HTTP chunked 인코딩: 64KB씩 모아서 보냄 */
    private final class Chunked implements Sink {
        private final byte[] buf = new byte[64 * 1024];
        private int n = 0;

        @Override public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                int k = Math.min(len, buf.length - n);
                System.arraycopy(b, off, buf, n, k);
                n += k; off += k; len -= k;
                if (n == buf.length) flushChunk();
            }
        }

        private void flushChunk() throws IOException {
            if (n == 0) return;
            byte[] sz = (Integer.toHexString(n) + "\r\n").getBytes(StandardCharsets.US_ASCII);
            io.write(sz, 0, sz.length);
            io.write(buf, 0, n);
            io.write(new byte[]{'\r', '\n'}, 0, 2);
            n = 0;
        }

        void finish() throws IOException {
            flushChunk();
            byte[] end = "0\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
            io.write(end, 0, end.length);
        }
    }

    private final byte[] rbuf = new byte[16 * 1024];
    private int rpos = 0, rlen = 0;

    private int readByte(int timeoutMs) throws IOException {
        if (rpos == rlen) {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (true) {
                int n = io.read(rbuf, 0, rbuf.length, 2000);
                if (n < 0) throw new IOException("프린터 연결이 끊겼어요");
                if (n > 0) { rpos = 0; rlen = n; break; }
                if (System.currentTimeMillis() > deadline) throw new IOException("프린터가 응답하지 않아요");
            }
        }
        return rbuf[rpos++] & 0xFF;
    }

    private String readLine(int timeoutMs) throws IOException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            int c = readByte(timeoutMs);
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) throw new IOException("HTTP 응답이 이상해요");
        }
        return sb.toString();
    }

    private Response readResponse() throws IOException {
        int timeout = 120000;     // 큰 작업은 프린터가 처리하는 동안 기다림
        String status;
        do { status = readLine(timeout); } while (status.isEmpty());
        // 100 Continue 등은 건너뜀
        while (status.startsWith("HTTP/1.1 1")) {
            while (!readLine(timeout).isEmpty()) { }
            do { status = readLine(timeout); } while (status.isEmpty());
        }
        int code = 0;
        String[] parts = status.split(" ");
        if (parts.length > 1) try { code = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) { }
        int contentLength = -1;
        boolean chunked = false;
        String line;
        while (!(line = readLine(timeout)).isEmpty()) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.startsWith("content-length:")) contentLength = Integer.parseInt(l.substring(15).trim());
            else if (l.startsWith("transfer-encoding:") && l.contains("chunked")) chunked = true;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (chunked) {
            while (true) {
                String sz = readLine(timeout);
                int semi = sz.indexOf(';');
                int n = Integer.parseInt((semi >= 0 ? sz.substring(0, semi) : sz).trim(), 16);
                if (n == 0) { while (!readLine(timeout).isEmpty()) { } break; }
                for (int k = 0; k < n; k++) body.write(readByte(timeout));
                readLine(timeout);
            }
        } else if (contentLength >= 0) {
            for (int k = 0; k < contentLength; k++) body.write(readByte(timeout));
        }
        Response r = body.size() >= 8 ? parse(body.toByteArray()) : new Response();
        r.httpStatus = code;
        if (body.size() < 8) r.status = -1;
        return r;
    }

    // ---------------- 자주 쓰는 요청 ----------------

    public Response getPrinterAttributes() throws IOException {
        Msg m = request(OP_GET_PRINTER_ATTRIBUTES)
                .str(T_NAME, "requesting-user-name", "android")
                .strs(T_KEYWORD, "requested-attributes",
                        "printer-make-and-model", "printer-state", "printer-state-reasons", "document-format-supported",
                        "pwg-raster-document-resolution-supported", "pwg-raster-document-type-supported",
                        "pwg-raster-document-sheet-back", "color-supported", "sides-supported",
                        "media-supported", "media-default", "print-color-mode-supported", "copies-supported")
                .group(0x03);
        return send(m.bytes(), null);
    }

    public Response cancelJob(int jobId) throws IOException {
        Msg m = request(OP_CANCEL_JOB)
                .integer(T_INTEGER, "job-id", jobId)
                .str(T_NAME, "requesting-user-name", "android")
                .group(0x03);
        return send(m.bytes(), null);
    }
}
