package com.zenika.thezaurus.resource.response;

import com.zenika.thezaurus.model.Conference;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFormat;
import com.zenika.thezaurus.model.TalkStatus;
import com.zenika.thezaurus.model.User;
import com.zenika.thezaurus.model.Visibility;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** Talk retourné à l'utilisateur courant, avec son droit de modification. */
public record TalkResponse(
        String id,
        String title,
        String description,
        List<User> speakers,
        String office,
        Conference conference,
        TalkStatus status,
        Visibility visibility,
        @Schema(anyOf = {TalkFormat.class, String.class}) String format,
        String date,
        String language,
        String notes,
        String slides,
        String replay,
        Integer audience,
        Boolean feedbackReminderSent,
        @Schema(required = true, readOnly = true) boolean canEdit) {

    public TalkResponse(Talk talk, boolean canEdit) {
        this(
                talk.id(),
                talk.title(),
                talk.description(),
                talk.speakers(),
                talk.office(),
                talk.conference(),
                talk.status(),
                talk.visibility(),
                talk.format(),
                talk.date(),
                talk.language(),
                talk.notes(),
                talk.slides(),
                talk.replay(),
                talk.audience(),
                talk.feedbackReminderSent(),
                canEdit);
    }
}
