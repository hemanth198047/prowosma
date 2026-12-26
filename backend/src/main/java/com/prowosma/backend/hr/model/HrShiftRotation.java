package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

/**
 * A repeating roster: the shifts follow one another, each for {@code stepDays} days, counting from {@code anchorDate}, then the cycle starts again.
 * Someone assigned to a rotation works whichever shift the cycle puts on each date.
 */
@Data
@Document("hr_shift_rotations")
public class HrShiftRotation {
    @Id private String id;
    private String organizationId;
    private String name;
    /** The date the first step begins; the pattern is counted from it (and backwards before it). */
    private String anchorDate;
    private int stepDays = 7;
    private List<String> shiftIds = new ArrayList<>();
    private boolean active = true;
}
