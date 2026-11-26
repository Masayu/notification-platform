package com.appfuxion.notify.delivery.rules;

import com.appfuxion.notify.shared.domain.Channel;
import java.time.LocalTime;
import java.time.ZonedDateTime;

/** Quiet hours: no SMS or PUSH between 22:00 and 08:00 recipient-local time, unless transactional. */
public class DndWindowRule implements Rule {

    private static final LocalTime QUIET_START = LocalTime.of(22, 0);
    private static final LocalTime QUIET_END = LocalTime.of(8, 0);

    @Override
    public RuleDecision evaluate(RuleContext c) {
        if (c.channel() == Channel.EMAIL || c.transactional()) {
            return RuleDecision.allow();
        }
        ZonedDateTime local = c.now().atZone(c.recipientZone());
        LocalTime time = local.toLocalTime();
        boolean evening = !time.isBefore(QUIET_START);
        boolean earlyMorning = time.isBefore(QUIET_END);
        if (!evening && !earlyMorning) {
            return RuleDecision.allow();
        }
        // Resolve 08:00 through the zone rules so DST shifts are honoured.
        var morning = local.toLocalDate().atTime(QUIET_END);
        if (evening) {
            morning = morning.plusDays(1);
        }
        return RuleDecision.delay(morning.atZone(c.recipientZone()).toInstant(), "Outside social hours (10pm-8am)");
    }
}
