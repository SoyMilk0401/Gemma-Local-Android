#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "conversation.h"
static LiteRtLmEngine* engine;
static bool cpu_engine;
static jbyteArray bytes(JNIEnv* e, const char* s) {
  size_t n = strlen(s);
  jbyteArray b = (*e)->NewByteArray(e, n);
  if (b) (*e)->SetByteArrayRegion(e, b, 0, n, (const jbyte*)s);
  return b;
}
static void fail(JNIEnv* e, const char* s) {
  if (!(*e)->ExceptionCheck(e))
    (*e)->ThrowNew(e, (*e)->FindClass(e, "java/lang/IllegalStateException"),
                   s ? s : "LiteRT failed");
}
#define C(x)                                     \
  if (litert_lm_##x) {                           \
    fail(e, litert_lm_get_last_error_message()); \
    goto out;                                    \
  }
JNIEXPORT void JNICALL Java_kr_local_gemma_Server_load(JNIEnv* e, jclass cls,
                                                       jstring model,
                                                       jstring dir, jint ctx,
                                                       jboolean mtp, jboolean cpu) {
  const char *path = (*e)->GetStringUTFChars(e, model, 0),
             *cache = (*e)->GetStringUTFChars(e, dir, 0);
  LiteRtLmEngineSettings* s = NULL;
  LiteRtLmSpeculativeDecodingConfig* d = NULL;
  C(engine_settings_create(path, cpu ? "cpu" : "gpu", NULL, NULL, &s))
  if (cpu) { C(engine_settings_set_num_threads(s, 4)) }
  C(engine_settings_set_cache_dir(s, cache))
  C(engine_settings_set_max_num_tokens(s, ctx))
  C(speculative_decoding_config_create(&d))
  C(speculative_decoding_config_set_mode(d, mtp ? 1 : 0))
  C(engine_settings_set_speculative_decoding_config(s, d))
  C(engine_settings_enable_benchmark(s))
  C(engine_create(s, &engine))
  cpu_engine = cpu;
out:
  if (s) litert_lm_engine_settings_delete(s);
  if (d) litert_lm_speculative_decoding_config_delete(d);
  (*e)->ReleaseStringUTFChars(e, model, path);
  (*e)->ReleaseStringUTFChars(e, dir, cache);
}
JNIEXPORT void JNICALL Java_kr_local_gemma_Server_unload(JNIEnv* e,
                                                         jclass cls) {
  if (engine) litert_lm_engine_delete(engine);
  engine = NULL;
}
typedef struct {
  JavaVM* vm;
  jobject sink;
  jmethodID method;
  char *err, *stats;
} Stream;
static void sendpart(void* p, const LiteRtLmStreamChunk* chunk) {
  Stream* s = p;
  bool final = false;
  const char* text = NULL;
  litert_lm_stream_chunk_is_final(chunk, &final);
  if (final) {
    litert_lm_stream_chunk_get_error(chunk, &text);
    if (text && *text) s->err = strdup(text);
    if (!s->err &&
        !litert_lm_stream_chunk_get_executor_stats_json(chunk, &text) && text)
      s->stats = strdup(text);
    return;
  }
  litert_lm_stream_chunk_get_text(chunk, &text);
  if (!text) return;
  JNIEnv* env;
  int attach = (*s->vm)->GetEnv(s->vm, (void**)&env, JNI_VERSION_1_6) != JNI_OK;
  if (attach && (*s->vm)->AttachCurrentThread(s->vm, &env, NULL)) return;
  jbyteArray b = bytes(env, text);
  (*env)->CallVoidMethod(env, s->sink, s->method, b);
  if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
  (*env)->DeleteLocalRef(env, b);
  if (attach) (*s->vm)->DetachCurrentThread(s->vm);
}
JNIEXPORT jbyteArray JNICALL Java_kr_local_gemma_Server_infer(
    JNIEnv* e, jclass cls, jobjectArray parts, jint max, jfloat temp,
    jint top_k, jfloat top_p, jboolean seeded, jint seed,
    jdoubleArray measurements, jobject sink) {
  LiteRtLmConversationConfig* cfg = NULL;
  LiteRtLmSessionConfig* sc = NULL;
  LiteRtLmConversation* conv = NULL;
  LiteRtLmSamplerParams* sp = NULL;
  LiteRtLmJsonResponse* r = NULL;
  char* a[4] = {0};
  jbyteArray ret = NULL;
  const char* text = NULL;
  Stream st = {0};
  if (!engine) {
    fail(e, "Engine offline");
    return NULL;
  }
  for (int i = 0; i < 4; i++) {
    jbyteArray b = (*e)->GetObjectArrayElement(e, parts, i);
    if (!b) continue;
    int n = (*e)->GetArrayLength(e, b);
    a[i] = calloc(n + 1, 1);
    if (!a[i]) {
      fail(e, "Allocation failed");
      goto out;
    }
    (*e)->GetByteArrayRegion(e, b, 0, n, (jbyte*)a[i]);
  }
  C(conversation_config_create(&cfg))
  if (cpu_engine) { C(conversation_config_set_extra_context(cfg, "{\"enable_thinking\":false}")) }
  C(session_config_create(&sc))
  C(session_config_set_max_output_tokens(sc, max))
  LiteRtLmSamplerType sampler = temp == 0   ? kLiteRtLmSamplerTypeGreedy
                                : top_p < 1 ? kLiteRtLmSamplerTypeTopP
                                            : kLiteRtLmSamplerTypeTopK;
  C(sampler_params_create(sampler, &sp))
  if (temp > 0) {
    C(sampler_params_set_top_k(sp, top_k))
    C(sampler_params_set_temperature(sp, temp))
    if (sampler == kLiteRtLmSamplerTypeTopP) {
      C(sampler_params_set_top_p(sp, top_p))
    }
    if (seeded) {
      C(sampler_params_set_seed(sp, seed))
    }
  }
  C(session_config_set_sampler_params(sc, sp))
  C(conversation_config_set_session_config(cfg, sc))
  if (a[0]) {
    C(conversation_config_set_system_message(cfg, a[0]))
  }
  if (a[1]) {
    C(conversation_config_set_tools(cfg, a[1]))
  }
  if (a[2]) {
    C(conversation_config_set_messages(cfg, a[2]))
  }
  C(conversation_create(engine, cfg, &conv))
  if (sink) {
    (*e)->GetJavaVM(e, &st.vm);
    st.sink = (*e)->NewGlobalRef(e, sink);
    st.method =
        (*e)->GetMethodID(e, (*e)->GetObjectClass(e, sink), "part", "([B)V");
    C(conversation_send_message_stream(conv, a[3], NULL, NULL, sendpart, &st))
    C(conversation_wait_until_done(conv))
    if (st.err)
      fail(e, st.err);
    else if (st.stats)
      ret = bytes(e, st.stats);
  } else {
    C(conversation_send_message(conv, a[3], NULL, NULL, &r))
    C(json_response_get_string(r, &text))
    ret = bytes(e, text);
  }
  if (measurements && !(*e)->ExceptionCheck(e)) {
    LiteRtLmBenchmarkInfo* b = NULL;
    if (!litert_lm_conversation_get_benchmark_info(conv, &b) && b) {
      jdouble v[5] = {-1, -1, -1, -1, -1};
      size_t count;
      if (!litert_lm_benchmark_info_get_prefill_token_count_at(b, 0, &count))
        v[0] = count;
      if (!litert_lm_benchmark_info_get_decode_token_count_at(b, 0, &count))
        v[1] = count;
      litert_lm_benchmark_info_get_prefill_tokens_per_sec_at(b, 0, &v[2]);
      litert_lm_benchmark_info_get_decode_tokens_per_sec_at(b, 0, &v[3]);
      litert_lm_benchmark_info_get_time_to_first_token(b, &v[4]);
      (*e)->SetDoubleArrayRegion(e, measurements, 0, 5, v);
      litert_lm_benchmark_info_delete(b);
    }
  }

out:
  if (r) litert_lm_json_response_delete(r);
  if (conv) litert_lm_conversation_delete(conv);
  if (st.sink) (*e)->DeleteGlobalRef(e, st.sink);
  free(st.err);
  free(st.stats);
  if (cfg) litert_lm_conversation_config_delete(cfg);
  if (sc) litert_lm_session_config_delete(sc);
  if (sp) litert_lm_sampler_params_delete(sp);
  for (int i = 0; i < 4; i++) free(a[i]);
  return ret;
}
