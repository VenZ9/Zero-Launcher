package net.kdt.pojavlaunch.zero.core;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class ZeroResultOperationLogAndRedactionTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void resultAndErrorPropagateFailuresCleanly() {
        ZeroResult<Integer> mapped = ZeroResult.ok(21).map("test", v -> v * 2);
        assertTrue(mapped.isSuccess());
        assertEquals(Integer.valueOf(42), mapped.requireValue());

        ZeroResult<String> failed = ZeroResult.<String>fail(
                ZeroError.Code.IO_ERROR,
                "zero.test",
                "Could not read accessToken=secret_abc_987"
        ).map("test", String::toUpperCase);
        assertTrue(failed.isFailure());
        assertEquals(ZeroError.Code.IO_ERROR, failed.getError().code);
        assertFalse(failed.getError().message.contains("secret_abc_987"));
    }

    @Test
    public void redactorMasksTokensHeadersPathsAndKeys() {
        String raw = "{\"accessToken\":\"tok_live_123\",\"username\":\"Steve\"}\n"
                + "Authorization: Bearer my.jwt.token\n"
                + "cmd: --accessToken tok_cli_456 --uuid u1\n"
                + "path: /data/user/0/com.zerolauncher.app/accounts/Steve.json";
        String clean = ZeroSecretRedactor.redact(raw);
        assertFalse(clean.contains("tok_live_123"));
        assertFalse(clean.contains("my.jwt.token"));
        assertFalse(clean.contains("tok_cli_456"));
        assertFalse(clean.contains("/accounts/Steve.json"));
        assertTrue(clean.contains("\"username\":\"Steve\""));
        assertFalse(ZeroSecretRedactor.containsPotentialSecret(clean));
    }

    @Test
    public void operationLogIsBoundedRedactedAndResilientToSinkExceptions() {
        ZeroOperationLog log = new ZeroOperationLog(16);
        AtomicInteger seen = new AtomicInteger();
        log.setSink(entry -> {
            seen.incrementAndGet();
            throw new RuntimeException("sink boom");
        });
        for (int i = 0; i < 20; i++) {
            log.info("zero.test", "op_" + i, "token=secret_" + i);
        }
        List<ZeroOperationLog.Entry> entries = log.snapshot();
        assertEquals(16, entries.size());
        assertEquals(20, seen.get());
        for (ZeroOperationLog.Entry entry : entries) {
            assertFalse(entry.message.contains("secret_"));
        }
    }

    @Test
    public void archiveSafetyRejectsTraversalAndResolvesSafeChildren() {
        File base = tempDir.getRoot();
        ZeroResult<File> ok = ZeroArchiveSafety.resolveSafeChild(base, "configs/options.txt");
        assertTrue(ok.isSuccess());

        ZeroResult<File> esc = ZeroArchiveSafety.resolveSafeChild(base, "../../etc/passwd");
        assertTrue(esc.isFailure());
        assertEquals(ZeroError.Code.PATH_TRAVERSAL, esc.getError().code);

        assertFalse(ZeroArchiveSafety.isSafeRelativePath("/absolute/path"));
        assertFalse(ZeroArchiveSafety.isSafeRelativePath("C:\\windows\\system32"));
    }

    @Test
    public void serviceRegistryCanResetBetweenTests() {
        ZeroSystemServices.Registry.clearAll();
        assertNull(ZeroSystemServices.Registry.profiles());
        assertNull(ZeroSystemServices.Registry.sync());
        assertNull(ZeroSystemServices.Registry.diagnostics());
        assertNull(ZeroSystemServices.Registry.extensions());
    }
}
