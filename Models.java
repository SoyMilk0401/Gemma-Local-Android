package kr.local.gemma;

import android.content.Context;
import java.io.File;
import java.util.Locale;

enum Models {
  E4B(3486040064L, "b36a48015f01c40eb6f973fc4dd3b7e67d1f734e",
      "5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d"),
  E2B(2481831936L, "c6a1202a829ddd234650c1adaebfa7215c935c8b",
      "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"),
  B12(6410108448L, "df3ff553432f708b7a32cf47246e275a5a7274a8",
      "c5906aebced63602be5e2681b7df34a44eee222c9143fd7d296a6aa75967cf7d"),
  Q2_CPU(2119843840L, "d166e081613cc1c9e0de88304a7c13f4273a0381",
      "c2438cb9c050220e667366b4beeca4daac56e693b226420674f53fc40f007c49", "2B", "int8"),
  Q4_CPU(2754166784L, "4682c96564b685add62fba681721d559cb04ea4e",
      "878e5d1926ecc4930e24c62de43a7038edeeb0c57446231086b139892984a5fd", "4B", "mixed_int4"),
  Q2(2043740160L, "b8a5aac35cd7d4d96bf281c29b01c92988414ab9",
      "971fb00d80e222ac3b51b6da2f5cc5ff50b985f370f5a4152cf4fbdbac066edf", "2B",
      "int8_fp16_gpu_composite_v0200"),
  Q2_MTP(2016041456L, "b8a5aac35cd7d4d96bf281c29b01c92988414ab9",
      "e53275a850a37bbc90c97585ed787ca40bfba20a037deddab1c645459596f35e", "2B",
      "int8_gpu_lookahead_v0210"),
  Q4(2399256576L, "598393e9548d831df216fe6b528be305769f1119",
      "f691016e145a00610a0b640e2402c0cce7286aa5a46dacc47c260108e80a9845", "4B",
      "mixed_int4_fp16_gpu_composite_v0200"),
  Q9(5988024320L, "aa524070d7d516ef52aea1099fff65a203851f02",
      "709c8175a93c8211b02c3b132b7271151463645b6f845d3d177175234b463007", "9B",
      "mixed_int4_fp16_gpu_composite_v0200");

  final long bytes;
  final String revision, hash;
  final String qwenSize, export;
  Models(long bytes, String revision, String hash) {
    this(bytes, revision, hash, null, null);
  }
  Models(long bytes, String revision, String hash, String qwenSize, String export) {
    this.qwenSize = qwenSize;
    this.export = export;
    this.bytes = bytes;
    this.revision = revision;
    this.hash = hash;
  }
  String variant() {
    return this == B12 ? "12B" : name();
  }
  boolean qwen() {
    return qwenSize != null;
  }
  boolean cpu() {
    return this == Q2_CPU || this == Q4_CPU;
  }
  String backend() {
    return cpu() ? "CPU" : "GPU";
  }
  boolean supportsMtp() {
    return !qwen() || this == Q2_MTP;
  }
  int contextLimit() {
    return this == B12 ? 512 : qwen() ? 4096 : 32000;
  }
  int initialContext() {
    return this == Q9 ? 512 : contextLimit();
  }
  String title() {
    if (qwen())
      return "Qwen3.5 " + qwenSize + (cpu() ? " CPU" : this == Q2_MTP ? " MTP · 실험용" : " GPU");
    return "Gemma 4 " + variant();
  }
  String size() {
    return String.format(Locale.US, "%.2f GB", bytes / 1e9);
  }
  String card() {
    if (qwen())
      return "https://huggingface.co/litert-community/Qwen3.5-" + qwenSize;
    return "https://huggingface.co/litert-community/gemma-4-" + variant() + "-it-litert-lm";
  }
  String url() {
    if (qwen())
      return card() + "/resolve/" + revision + "/Qwen3.5-" + qwenSize + "_" + export + ".litertlm";
    return card() + "/resolve/" + revision + "/gemma-4-" + variant() + "-it"
        + (this == B12 ? "-gpu" : "") + ".litertlm";
  }
  File target(Context c) {
    if (qwen())
      return new File(c.getFilesDir(), "qwen-" + name().toLowerCase(Locale.ROOT) + ".litertlm");
    return new File(c.getFilesDir(),
        this == E4B ? "gem.litertlm" : "gem-" + variant().toLowerCase(Locale.ROOT) + ".litertlm");
  }
  File partial(Context c) {
    return new File(c.getFilesDir(), name() + ".part");
  }
  File file(Context c) {
    File f = target(c);
    if (this == E4B && f.length() != bytes && c.getExternalFilesDir(null) != null) {
      File legacy = new File(c.getExternalFilesDir(null), "gem.litertlm");
      if (legacy.length() == bytes)
        return legacy;
    }
    return f;
  }
  boolean installed(Context c) {
    return file(c).length() == bytes;
  }
  boolean removeInstalled(Context c, File expected) {
    File current = file(c);
    if (!current.equals(expected) || current.length() != bytes || !current.delete())
      return false;
    if (selected(c) == this) {
      c.getSharedPreferences("models", 0).edit().remove("selected").apply();
      for (Models candidate : values()) {
        if (candidate.installed(c)) {
          candidate.select(c);
          break;
        }
      }
    }
    return true;
  }
  static Models selected(Context c) {
    return valueOf(c.getSharedPreferences("models", 0).getString("selected", "E4B"));
  }
  void select(Context c) {
    c.getSharedPreferences("models", 0).edit().putString("selected", name()).apply();
  }
}
