package taninim.fb;

import static java.util.Objects.requireNonNull;

import module java.base;

import com.github.kjetilv.uplift.json.anno.JsonRecord;

@JsonRecord
public record ExtUser(String name, String id) {

    public ExtUser {
        requireNonNull(name, "name");
        requireNonNull(id, "id");
    }

    public boolean hasId(String id) {
        return this.id.equals(id);
    }
}
