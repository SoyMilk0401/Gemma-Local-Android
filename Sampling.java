package kr.local.gemma;
import org.json.*;
final class Sampling {
  static final String DEFAULTS = "0,40,1,,512";
  final float temperature, topP;
  final int topK, max;
  final Integer seed;
  Sampling(float temperature, int topK, float topP, Integer seed, int max) {
    if (!Float.isFinite(temperature) || temperature < 0 || topK < 1 || !Float.isFinite(topP)
        || topP < 0 || topP > 1 || max < 1 || max > 2048)
      throw new IllegalArgumentException("Temperature ≥ 0, Top-K ≥ 1, Top-P 0~1, 출력 1~2,048");
    this.temperature = temperature;
    this.topK = topK;
    this.topP = topP;
    this.seed = seed;
    this.max = max;
  }
  static Sampling parse(String text) {
    String[] a = text.split(",", -1);
    try {
      return new Sampling(Float.parseFloat(a[0]), Integer.parseInt(a[1]), Float.parseFloat(a[2]),
          a[3].isEmpty() ? null : Integer.valueOf(a[3]), Integer.parseInt(a[4]));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("옵션에 유효한 숫자를 입력하세요.");
    }
  }
  Sampling override(JSONObject req) throws JSONException {
    return new Sampling(req.has("temperature") ? (float) req.getDouble("temperature") : temperature,
        req.has("top_k") ? req.getInt("top_k") : topK,
        req.has("top_p") ? (float) req.getDouble("top_p") : topP,
        req.has("seed") ? Integer.valueOf(req.getInt("seed")) : seed,
        Math.min(2048, Math.max(1, req.has("max_tokens") ? req.getInt("max_tokens") : max)));
  }
}
