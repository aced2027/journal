package com.tradenotbook.meridian.support;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Collision-resistant ids with the same shape as Prisma's cuid()
 * ('c' + base36 timestamp + random suffix) so existing data and exports
 * keep a uniform id format.
 */
public final class Ids {

    private static final SecureRandom RNG = new SecureSecureRandom();

    private Ids() {
    }

    public static String cuid() {
        long ts = System.currentTimeMillis();
        String timePart = Long.toString(ts, 36);
        byte[] buf = new byte[9];
        RNG.nextBytes(buf);
        String randPart = Base64.getUrlEncoder().withoutPadding().encodeToString(buf)
                .replace("-", "").replace("_", "");
        return ("c" + timePart + randPart).substring(0, Math.min(25, 1 + timePart.length() + randPart.length()));
    }

    private static final class SecureSecureRandom extends SecureRandom {
    }
}
