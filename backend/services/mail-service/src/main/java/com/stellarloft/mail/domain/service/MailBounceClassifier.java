package com.stellarloft.mail.domain.service;

import jakarta.mail.SendFailedException;
import org.springframework.mail.MailSendException;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * SMTP 硬退信分类：只认「发送时 SMTP 明确拒收该收件人」。
 *
 * <p>异常链与 {@code MailSendException.failedMessages} 的 value/cause 均递归检查；
 * 任一 {@link SendFailedException} 有 validSent 地址时，不把部分成功判为永久重投。
 * 连接超时、DNS、4xx、IO 仍属瞬时失败。
 */
public final class MailBounceClassifier {

    public static final String PERMANENT = "PERMANENT";
    private static final int MAX_CAUSE_DEPTH = 8;

    private MailBounceClassifier() {
    }

    public static boolean isPermanent(Throwable error) {
        if (error == null) {
            return false;
        }
        if (visit(error, 0, Collections.newSetFromMap(new IdentityHashMap<>()), true)) {
            return false;
        }
        return visit(error, 0, Collections.newSetFromMap(new IdentityHashMap<>()), false);
    }

    private static boolean visit(Throwable error, int depth, Set<Throwable> visited, boolean validSentPass) {
        if (error == null || depth >= MAX_CAUSE_DEPTH || !visited.add(error)) {
            return false;
        }
        if (validSentPass) {
            if (error instanceof SendFailedException sendFailed
                    && sendFailed.getValidSentAddresses() != null
                    && sendFailed.getValidSentAddresses().length > 0) {
                return true;
            }
        } else if (hasInvalidAddresses(error)) {
            return true;
        }
        if (error.getCause() != error && visit(error.getCause(), depth + 1, visited, validSentPass)) {
            return true;
        }
        if (error instanceof MailSendException sendException && sendException.getFailedMessages() != null) {
            for (Exception failed : sendException.getFailedMessages().values()) {
                if (visit(failed, depth + 1, visited, validSentPass)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasInvalidAddresses(Throwable error) {
        return error instanceof SendFailedException sendFailed
                && sendFailed.getInvalidAddresses() != null
                && sendFailed.getInvalidAddresses().length > 0;
    }
}
