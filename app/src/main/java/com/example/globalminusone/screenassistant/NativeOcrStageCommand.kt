package com.example.globalminusone.screenassistant

/**
 * Hardened shell stage/launch command builders for Root `gmo-ocr-native`.
 * Avoids world/shell-writable `/data/local/tmp` by staging in `0700` `root:root` `/data/local/gmo-ocr-root-v1`,
 * rejects symlinks, and validates binary SHA-256 digests when `sha256sum` is present.
 */
internal object NativeOcrStageCommand {
    const val ROOT_STAGE_DIR = "/data/local/gmo-ocr-root-v1"

    fun buildStageCommand(
        execPath: String,
        ortPath: String,
        execSha256: String,
        ortSha256: String,
        stamp: String
    ): String {
        val dir = ROOT_STAGE_DIR
        val bin = "$dir/gmo-ocr-native"
        val lib = "$dir/libonnxruntime.so"
        val verifyChecksums =
            "if command -v sha256sum >/dev/null 2>&1; then " +
                "e1=\$(sha256sum '$bin' 2>/dev/null | awk '{print \$1}'); " +
                "e2=\$(sha256sum '$lib' 2>/dev/null | awk '{print \$1}'); " +
                "[ \"\$e1\" = '$execSha256' ] && [ \"\$e2\" = '$ortSha256' ]; " +
                "else true; fi"
        return "if [ -L $dir ]; then rm -f $dir; fi && " +
            "mkdir -p $dir && chown 0:0 $dir && chmod 0700 $dir && " +
            "s=\$(cat $dir/.stamp 2>/dev/null || true); " +
            "if [ \"\$s\" != '$stamp' ] || [ ! -x $bin ] || [ -L $bin ] || " +
            "[ ! -x $lib ] || [ -L $lib ] || ! ($verifyChecksums); then " +
            "rm -f $bin $lib $dir/.stamp && " +
            "cp -f '$execPath' $bin && cp -f '$ortPath' $lib && " +
            "chown 0:0 $bin $lib && chmod 0700 $bin $lib && " +
            "(chcon u:object_r:shell_data_file:s0 $dir $bin $lib 2>/dev/null || true) && " +
            "printf '%s' '$stamp' > $dir/.stamp && chmod 0600 $dir/.stamp; fi"
    }

    fun buildDaemonExecCommand(): String =
        "[ ! -L $ROOT_STAGE_DIR ] && [ ! -L $ROOT_STAGE_DIR/gmo-ocr-native ] && " +
            "cd $ROOT_STAGE_DIR && export LD_LIBRARY_PATH=$ROOT_STAGE_DIR && " +
            "exec $ROOT_STAGE_DIR/gmo-ocr-native || exit 79"
}
