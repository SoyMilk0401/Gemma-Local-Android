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
        "c5906aebced63602be5e2681b7df34a44eee222c9143fd7d296a6aa75967cf7d");

    final long bytes;
    final String revision, hash;
    Models(long bytes, String revision, String hash) {
        this.bytes = bytes;
        this.revision = revision;
        this.hash = hash;
    }
    String variant() { return this == B12 ? "12B" : name(); }
    String title() { return "Gemma 4 " + variant(); }
    String size() { return String.format(Locale.US, "%.2f GB", bytes / 1e9); }
    String card() { return "https://huggingface.co/litert-community/gemma-4-"+variant()+"-it-litert-lm"; }
    String url() { return card()+"/resolve/"+revision+"/gemma-4-"+variant()+"-it"+(this == B12 ? "-gpu" : "")+".litertlm"; }
    File target(Context c) {
        return new File(c.getFilesDir(), this == E4B ? "gem.litertlm" : "gem-"+variant().toLowerCase(Locale.ROOT)+".litertlm");
    }
    File partial(Context c) { return new File(c.getFilesDir(), name()+".part"); }
    File file(Context c) {
        File f = target(c);
        if (this == E4B && f.length() != bytes && c.getExternalFilesDir(null) != null) {
            File legacy = new File(c.getExternalFilesDir(null), "gem.litertlm");
            if (legacy.length() == bytes) return legacy;
        }
        return f;
    }
    boolean installed(Context c) { return file(c).length() == bytes; }
    static Models selected(Context c) {
        return valueOf(c.getSharedPreferences("models",0).getString("selected","E4B"));
    }
    void select(Context c) {
        c.getSharedPreferences("models",0).edit().putString("selected",name()).apply();
    }
}
