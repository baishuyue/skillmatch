package com.dgut.skillmatch.llm;

import java.io.IOException;
import java.util.Arrays;

/** 不被 UI 或导出层引用。返回的记录仅在内部 I/O 作用域内使用。 */
interface AiCredentialVault {
    boolean supported();
    Entry load() throws IOException;
    void store(Entry entry) throws IOException;
    void clear() throws IOException;

    record Entry(boolean enabled, char[] key) implements AutoCloseable {
        @Override public void close() { Arrays.fill(key, '\0'); }
        @Override public String toString() { return "Entry[enabled=" + enabled + "]"; }
    }
}
