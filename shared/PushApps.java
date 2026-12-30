package dev.forstnova.quiet;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Shared by the root task manager and the system-server wake policy. */
final class PushApps {
    static final Set<String> PROTECTED = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim", "com.tencent.wework",
            "org.telegram.group", "org.telegram.messenger", "org.telegram.messenger.web",
            "com.discord", "com.whatsapp", "com.whatsapp.w4b", "org.thoughtcrime.securesms",
            "com.alibaba.android.rimet", "com.ss.android.lark", "com.larksuite.suite",
            "com.android.email", "com.google.android.gm", "com.microsoft.office.outlook",
            "com.heytap.mcs", "com.coloros.mcs", "com.oplus.mcs", "com.google.android.gms",
            "com.google.android.gsf", "com.xiaomi.xmsf", "com.huawei.hwid")));

    private PushApps() {}
}
