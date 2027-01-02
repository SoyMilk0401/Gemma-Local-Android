package kr.local.gemma;
import android.content.Context;
import android.net.Uri;
import java.io.*;
import java.util.function.Consumer;

final class ModelImport {
  static Models install(Context context, Uri uri, Consumer<String> progress) throws Exception {
    File tmp = new File(context.getFilesDir(), "import.tmp");
    try {
      long limit = 0;
      for (Models model : Models.values()) limit = Math.max(limit, model.bytes);
      long total = 0;
      try (InputStream in = context.getContentResolver().openInputStream(uri);
          OutputStream out = new FileOutputStream(tmp)) {
        if (in == null)
          throw new IOException("파일을 열 수 없습니다.");
        byte[] buffer = new byte[1048576];
        int count;
        while ((count = in.read(buffer)) != -1) {
          total += count;
          if (total > limit)
            throw new IOException("모델 크기가 다릅니다");
          out.write(buffer, 0, count);
          progress.accept("복사 중  " + total / 1000000 + " MB");
        }
      }
      for (Models model : Models.values()) {
        if (model.bytes != total)
          continue;
        progress.accept("SHA-256 검증 중");
        Transfer.verify(tmp, model, false);
        if (!model.installed(context) && !tmp.renameTo(model.target(context)))
          throw new IOException("저장 실패");
        return model;
      }
      throw new IOException("지원 모델과 파일 크기가 일치하지 않습니다.");
    } finally {
      tmp.delete();
    }
  }
}
