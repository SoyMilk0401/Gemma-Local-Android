package kr.local.gemma;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.*;
import java.net.Socket;
import java.util.*;
import org.json.*;

final class Client implements Runnable {
  private final Server service;
  static JSONObject obj(Object... a) throws JSONException {
    JSONObject j = new JSONObject();
    for (int i = 0; i < a.length; i += 2) j.put((String) a[i], a[i + 1]);
    return j;
  }

  Socket s;
  String ip;
  OutputStream out;
  boolean sent, streaming;
  String id = "chatcmpl-" + UUID.randomUUID();
  long now = System.currentTimeMillis() / 1000;
  Client(Server service, Socket s, String ip) {
    this.service = service;
    this.s = s;
    this.ip = ip;
  }
  void write(String str) throws IOException {
    out.write(str.getBytes(UTF_8));
    out.flush();
  }
  void reply(int code, String type, String body) throws IOException {
    sent = true;
    write("HTTP/1.1 " + code + (code == 200 ? " OK" : " Error") + "\r\nContent-Type: " + type
        + "; charset=utf-8\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n" + body);
  }
  void json(int code, Object o) throws IOException {
    reply(code, "application/json", o.toString());
  }
  void request() throws Exception {
    s.setSoTimeout(15000);
    out = s.getOutputStream();
    InputStream in = new BufferedInputStream(s.getInputStream());
    StringBuilder header = new StringBuilder();
    int tail = 0;
    while (tail != 0x0d0a0d0a) {
      int c = in.read();
      if (c < 0 || header.length() > 16384)
        throw new IOException("HTTP header");
      header.append((char) c);
      tail = tail << 8 | c;
    }
    String[] lines = header.toString().split("\r\n");
    Map<String, String> hdr = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (int k = 1; k < lines.length; k++) {
      int p = lines[k].indexOf(':');
      if (p > 0)
        hdr.put(lines[k].substring(0, p), lines[k].substring(p + 1).trim());
    }
    String host = hdr.get("Host");
    if (!(ip + ":8080").equals(host) && !(ip.equals("127.0.0.1") && "localhost:8080".equals(host))
        || hdr.containsKey("Origin") && !("http://" + host).equals(hdr.get("Origin"))) {
      json(403, "{}");
      return;
    }
    String path = lines[0].split(" ")[1];
    if (path.equals("/health")) {
      json(Server.ready ? 200 : 503,
          obj("status", Server.ready ? "ok" : "loading", "engine", "LiteRT-LM " + Models.selected(service).backend(), "model",
              Models.selected(service).title(), "context", service.ctx, "mtp", service.mtp));
      return;
    }
    if (!Server.ready) {
      json(503, "{}");
      return;
    }
    if (path.equals("/v1/models")) {
      json(200,
          obj("object", "list", "data",
              new JSONArray().put(obj("id", "local", "object", "model", "owned_by", "local"))));
      return;
    }
    if (path.equals("/")) {
      try (BufferedReader r = new BufferedReader(
               new InputStreamReader(service.getAssets().open("chat.html"), UTF_8))) {
        StringBuilder page = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) page.append(line).append('\n');
        reply(200, "text/html",
            page.toString().replace("Adreno GPU", Models.selected(service).backend()).replace("Gemma 4 E4B", Models.selected(service).title()));
      }
      return;
    }
    if (!lines[0].startsWith("POST /v1/chat/completions ")) {
      json(404, "{}");
      return;
    }
    int size = Integer.parseInt(hdr.get("Content-Length"));
    if (size < 1 || size > 1048576) {
      json(413, "{}");
      return;
    }
    byte[] buf = new byte[size];
    new DataInputStream(in).readFully(buf);
    complete(new JSONObject(new String(buf, UTF_8)));
  }
  private void complete(JSONObject req) throws Exception {
    JSONArray m = req.getJSONArray("messages"), tools = req.optJSONArray("tools");
    boolean jsonTools = Models.selected(service) == Models.Q2_CPU && tools != null && tools.length() > 0
        && m.length() > 0 && "user".equals(m.getJSONObject(m.length()-1).optString("role"))
        && m.getJSONObject(m.length()-1).opt("content") instanceof String
        && !"none".equals(req.optString("tool_choice"));
    if (jsonTools) {
      JSONObject last = m.getJSONObject(m.length()-1);
      last.put("content", "Available functions: " + tools + "\nRequest: " + last.getString("content")
          + "\nFor tool calls respond only with JSON: {\"name\":\"function_name\",\"arguments\":{\"argument_name\":\"value\"}}. "
          + "Use exact function and parameter names from the available functions. No code or explanation.");
    }
    byte[][] a = new byte[4][];
    if (m.getJSONObject(0).getString("role").equals("system"))
      a[0] = m.remove(0).toString().getBytes(UTF_8);
    if (!jsonTools && tools != null && tools.length() > 0 && !"none".equals(req.optString("tool_choice")))
      a[1] = tools.toString().getBytes(UTF_8);
    if (m.length() == 0)
      throw new JSONException("messages");
    a[3] = m.remove(m.length() - 1).toString().getBytes(UTF_8);
    if (m.length() > 0)
      a[2] = m.toString().getBytes(UTF_8);
    boolean stream = req.optBoolean("stream");
    Sampling options = service.defaults.override(req);
    synchronized (service.gate) {
      if (!Server.ready) {
        json(503, "{}");
        return;
      }
      if (stream) {
        streaming = true;
        reply(200, "text/event-stream", "");
      }
      long begin = System.nanoTime();
      boolean ok = false;
      ServingLog.begin();
      try {
        boolean live = stream && a[1] == null && !jsonTools;
        double[] measurements = {-1, -1, -1, -1, -1};
        byte[] ret = Server.infer(a, options.max, options.temperature, options.topK, options.topP,
            options.seed != null, options.seed == null ? 0 : options.seed, measurements,
            live ? this : null);
        String metrics = ServingLog.metrics(measurements, service.ctx, service.mtp, ret, live);
        Server.timing =
            String.format(Locale.US, "최근 응답 %.2f초", (System.nanoTime() - begin) / 1e9);
        String reason = "stop";
        if (ret != null && !live) {
          JSONObject msg = normalize(ret);
          if (jsonTools) convertToolJson(msg, tools);
          if (msg.has("tool_calls"))
            reason = "tool_calls";
          if (stream)
            event(response(msg, JSONObject.NULL));
          else
            json(200, response(msg, reason));
        }
        if (stream) {
          event(response(new JSONObject(), reason));
          write("data: [DONE]\n\n");
        }
        ok = true;
        ServingLog.requestMetrics = metrics;
        ServingLog.record(service, metrics.replace('\n', ' '));
      } finally {
        long ms = (System.nanoTime() - begin) / 1000000;
        ServingLog.finish(ok, ms);
        ServingLog.record(service,
            (ok ? "REQUEST_OK" : "REQUEST_FAILED") + " " + ms + " ms stream=" + stream
                + " tools=" + (tools != null && tools.length() > 0));
      }
    }
  }
  private void convertToolJson(JSONObject message, JSONArray tools) throws JSONException {
    String text = message.optString("content").trim();
    if (!text.startsWith("{") || !text.endsWith("}")) return;
    JSONObject candidate;
    try {
      JSONTokener tokens = new JSONTokener(text);
      candidate = new JSONObject(tokens);
      if (tokens.nextClean() != 0 || candidate.length() != 2) return;
    } catch (JSONException invalid) {
      return;
    }
    JSONObject args = candidate.optJSONObject("arguments");
    if (args == null) return;
    for (int i = 0; i < tools.length(); i++) {
      JSONObject tool = tools.getJSONObject(i).getJSONObject("function");
      String name = tool.getString("name");
      if (!name.equals(candidate.optString("name"))) continue;
      JSONObject schema = tool.optJSONObject("parameters");
      JSONObject fields = schema == null ? null : schema.optJSONObject("properties");
      JSONArray required = schema == null ? null : schema.optJSONArray("required");
      if (required != null) {
        for (int j=0; j<required.length(); j++)
          if (args.isNull(required.getString(j))) return;
      }
      Iterator<String> keys = args.keys();
      while (keys.hasNext()) {
        String key = keys.next();
        if (fields == null || !fields.has(key)) return;
      }
      JSONObject call = obj("id", "call_" + UUID.randomUUID(), "type", "function",
          "function", obj("name", name, "arguments", args.toString()));
      if (streaming) call.put("index",0);
      message.put("content",JSONObject.NULL);
      message.put("tool_calls",new JSONArray().put(call));
      return;
    }
  }
  JSONObject normalize(byte[] raw) throws Exception {
    JSONObject m = new JSONObject(new String(raw, UTF_8));
    JSONArray parts = m.optJSONArray("content");
    if (parts != null) {
      StringBuilder t = new StringBuilder();
      for (int i = 0; i < parts.length(); i++)
        t.append(parts.getJSONObject(i).optString("text", ""));
      m.put("content", t.toString());
    }
    JSONArray tools = m.optJSONArray("tool_calls");
    if (tools != null && tools.length() > 0)
      for (int i = 0; i < tools.length(); i++) {
        JSONObject call = tools.getJSONObject(i), f = call.getJSONObject("function");
        if (!call.has("id"))
          call.put("id", "call_" + UUID.randomUUID());
        call.put("type", "function");
        if (streaming)
          call.put("index", i);
        if (!(f.get("arguments") instanceof String))
          f.put("arguments", f.get("arguments").toString());
      }
    else
      m.remove("tool_calls");
    if (!m.has("role") && !streaming)
      m.put("role", "assistant");
    return m;
  }
  JSONObject response(JSONObject msg, Object end) throws Exception {
    return obj("id", id, "created", now, "model", "local", "object",
        streaming ? "chat.completion.chunk" : "chat.completion", "choices",
        new JSONArray().put(
            obj("index", 0, streaming ? "delta" : "message", msg, "finish_reason", end)));
  }
  void event(JSONObject o) throws IOException {
    write("data: " + o + "\n\n");
  }
  // JNI calls this method for each streaming chunk.
  public void part(byte[] raw) {
    try {
      event(response(normalize(raw), JSONObject.NULL));
    } catch (Exception ignored) {
    }
  }
  public void run() {
    try {
      request();
    } catch (Exception e) {
      try {
        JSONObject error = obj("error", obj("message", e.toString()));
        if (!sent)
          json(400, error);
        else if (streaming) {
          event(error);
          write("data: [DONE]\n\n");
        }
      } catch (Exception ignored) {
      }
    } finally {
      try {
        s.close();
      } catch (Exception ignored) {
      }
    }
  }
}
