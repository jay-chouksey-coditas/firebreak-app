package com.firebreak.timeline.internal.domain;

import com.firebreak.common.UserId;
import com.firebreak.timeline.api.AnnotationId;
import com.firebreak.timeline.api.AnnotationView;
import java.time.Instant;

/** A comment on an entry by one user. Annotations are not deleted (specs 7); the author may edit the text. */
public final class Annotation {

    private final AnnotationId id;
    private final UserId author;
    private String text;
    private final Instant createdAt;
    private Instant editedAt;

    public Annotation(AnnotationId id, UserId author, String text, Instant createdAt, Instant editedAt) {
        this.id = id;
        this.author = author;
        this.text = text;
        this.createdAt = createdAt;
        this.editedAt = editedAt;
    }

    public AnnotationId id() {
        return id;
    }

    public UserId author() {
        return author;
    }

    public String text() {
        return text;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant editedAt() {
        return editedAt;
    }

    void edit(String newText, Instant at) {
        this.text = newText;
        this.editedAt = at;
    }

    public AnnotationView view() {
        return new AnnotationView(id, author, text, createdAt, editedAt);
    }
}
