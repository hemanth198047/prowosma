package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A versioned file layout for a statutory return, challan or bank payment file, held as data. Nothing is shipped: a layout exists only because someone typed it in from an
 * official or bank document, with the link, the day it was checked and (before any file made from it can be approved) a sign-off by a second person. Append-only.
 */
@Data
@Document("pay_formats")
public class PayFormat {
    @Id private String id;
    private String organizationId;
    /** What the file is for, e.g. EPF_RETURN, ESI_RETURN, BANK_PAYMENT, TDS_RETURN. */
    private String key;
    private int version;
    private String name;
    /** The authority or bank that defines the layout. */
    private String authority;
    private String sourceTitle;
    private String sourceUrl;
    private String verifiedOn;
    /** First month the layout applies. */
    private String effectiveFrom;
    /** Who is in the file: EPF members, ESI members or everyone with a pay. */
    private String population;
    /** Column separator; empty for fixed-width files. */
    private String delimiter;
    private String lineEnding;
    private String extension;
    private boolean header;
    private List<Column> columns = new ArrayList<>();
    private String createdBy;
    private Instant createdAt;
    private String signedOffBy;
    private String signedOffRole;
    private String signedOffName;
    private Instant signedOffAt;

    @Data public static class Column {
        private String header;
        /** One of the fields this system can supply; see {@link HrStatExports#FIELDS}. */
        private String field;
        /** TEXT, INTEGER (rounded half up to whole units) or DECIMAL (with scale). */
        private String type;
        private int scale;
        /** Fixed width; 0 for none. */
        private int width;
        private String align;
        private String pad;
        private int maxLength;
        private boolean required;
        private boolean upper;
    }
}
