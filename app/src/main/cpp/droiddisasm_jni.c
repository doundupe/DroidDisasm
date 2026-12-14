#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <capstone/capstone.h>

/*
 * DroidDisasm decoder bridge.
 *
 * One call decodes a whole buffer and returns newline-separated records:
 *
 *   addressHex \t size \t bytesHex \t mnemonic \t operands
 *
 * Bytes are lower-case hex without separators, so the Java layer can show
 * the exact encoding next to each instruction.
 */

static char *append_text(char *buffer, size_t *used, size_t *capacity,
                         const char *text, size_t length) {
    if (*used + length + 1 > *capacity) {
        size_t next = *capacity == 0 ? 8192 : *capacity;
        while (*used + length + 1 > next) next *= 2;
        char *grown = (char *) realloc(buffer, next);
        if (grown == NULL) {
            free(buffer);
            return NULL;
        }
        buffer = grown;
        *capacity = next;
    }
    memcpy(buffer + *used, text, length);
    *used += length;
    buffer[*used] = '\0';
    return buffer;
}

static void append_hex(char *out, const uint8_t *bytes, size_t size) {
    static const char digits[] = "0123456789abcdef";
    for (size_t i = 0; i < size; i++) {
        out[i * 2] = digits[bytes[i] >> 4];
        out[i * 2 + 1] = digits[bytes[i] & 0x0f];
    }
    out[size * 2] = '\0';
}

JNIEXPORT jstring JNICALL
Java_dev_droiddisasm_core_Native_disasm(
        JNIEnv *env, jclass clazz, jbyteArray code, jlong address,
        jint arch, jint mode, jint maxInsns) {
    (void) clazz;
    if (code == NULL || maxInsns <= 0) return NULL;

    jsize length = (*env)->GetArrayLength(env, code);
    if (length <= 0) return (*env)->NewStringUTF(env, "");

    jbyte *bytes = (*env)->GetByteArrayElements(env, code, NULL);
    if (bytes == NULL) return NULL;

    csh handle;
    if (cs_open((cs_arch) arch, (cs_mode) mode, &handle) != CS_ERR_OK) {
        (*env)->ReleaseByteArrayElements(env, code, bytes, JNI_ABORT);
        return NULL;
    }
    cs_option(handle, CS_OPT_DETAIL, CS_OPT_OFF);

    uint64_t base = (uint64_t) address;
    const uint8_t *cursor = (const uint8_t *) bytes;
    size_t remaining = (size_t) length;
    int emitted = 0;

    char *out = NULL;
    size_t used = 0;
    size_t capacity = 0;

    /* Fallback width when Capstone refuses a byte sequence. Thumb is 2, the
       rest decode in 4-byte words (x86 in single bytes). */
    size_t skip = 4;
    if ((cs_arch) arch == CS_ARCH_X86) {
        skip = 1;
    } else if ((cs_arch) arch == CS_ARCH_ARM && ((cs_mode) mode & CS_MODE_THUMB)) {
        skip = 2;
    }

    while (remaining > 0 && emitted < maxInsns) {
        cs_insn *insn = NULL;
        size_t decoded = cs_disasm(handle, cursor, remaining, base, 1, &insn);
        if (decoded == 0 || insn == NULL) {
            size_t step = skip;
            if (step > remaining) step = remaining;

            char hex[40];
            if (step > 16) step = 16;
            append_hex(hex, cursor, step);

            char line[128];
            int line_len = snprintf(line, sizeof(line), "%llx\t%u\t%s\t.byte\t\n",
                                    (unsigned long long) base,
                                    (unsigned) step, hex);
            if (line_len > 0) {
                size_t text_len = (size_t) line_len;
                if (text_len >= sizeof(line)) text_len = sizeof(line) - 1;
                out = append_text(out, &used, &capacity, line, text_len);
                if (out == NULL) {
                    cs_close(&handle);
                    (*env)->ReleaseByteArrayElements(env, code, bytes, JNI_ABORT);
                    return NULL;
                }
                emitted++;
            }
            cursor += step;
            base += step;
            remaining -= step;
            continue;
        }

        char hex[40];
        append_hex(hex, insn[0].bytes, insn[0].size);

        char line[384];
        int line_len = snprintf(line, sizeof(line), "%llx\t%u\t%s\t%s\t%s\n",
                                (unsigned long long) insn[0].address,
                                insn[0].size, hex,
                                insn[0].mnemonic, insn[0].op_str);
        unsigned consumed = (unsigned) insn[0].size;
        cs_free(insn, decoded);

        if (line_len <= 0) break;
        size_t text_len = (size_t) line_len;
        if (text_len >= sizeof(line)) text_len = sizeof(line) - 1;
        out = append_text(out, &used, &capacity, line, text_len);
        if (out == NULL) {
            cs_close(&handle);
            (*env)->ReleaseByteArrayElements(env, code, bytes, JNI_ABORT);
            return NULL;
        }
        emitted++;

        if (consumed == 0 || consumed > remaining) break;
        cursor += consumed;
        base += consumed;
        remaining -= consumed;
    }

    cs_close(&handle);
    (*env)->ReleaseByteArrayElements(env, code, bytes, JNI_ABORT);
    if (out == NULL) return (*env)->NewStringUTF(env, "");
    jstring result = (*env)->NewStringUTF(env, out);
    free(out);
    return result;
}

JNIEXPORT jstring JNICALL
Java_dev_droiddisasm_core_Native_capstoneVersion(JNIEnv *env, jclass clazz) {
    (void) clazz;
    int major = 0;
    int minor = 0;
    cs_version(&major, &minor);
    char text[32];
    snprintf(text, sizeof(text), "%d.%d", major, minor);
    return (*env)->NewStringUTF(env, text);
}

JNIEXPORT jint JNICALL
Java_dev_droiddisasm_core_Native_archArm(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return (jint) CS_ARCH_ARM;
}

JNIEXPORT jint JNICALL
Java_dev_droiddisasm_core_Native_archArm64(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return (jint) CS_ARCH_ARM64;
}

JNIEXPORT jint JNICALL
Java_dev_droiddisasm_core_Native_modeArm(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return (jint) CS_MODE_ARM;
}

JNIEXPORT jint JNICALL
Java_dev_droiddisasm_core_Native_modeThumb(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return (jint) CS_MODE_THUMB;
}

JNIEXPORT jint JNICALL
Java_dev_droiddisasm_core_Native_modeLittleEndian(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return (jint) CS_MODE_LITTLE_ENDIAN;
}
