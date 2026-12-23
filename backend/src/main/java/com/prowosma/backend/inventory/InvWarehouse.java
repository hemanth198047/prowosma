package com.prowosma.backend.inventory;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;
import java.math.BigDecimal;

@Data
@Document("inv_warehouses")
public class InvWarehouse {
    @Id private String id;
    private String organizationId;
    private String code;
    private String name;
    private String address;
    private boolean active = true;
}
