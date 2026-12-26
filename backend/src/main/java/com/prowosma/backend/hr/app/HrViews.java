package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.model.HrEmployee;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The only place an employee becomes a response. Each key is added explicitly for a tier, so a field added to the entity later is hidden until
 * someone decides which tier may see it. Nothing else in the module may return an {@link HrEmployee}.
 */
public final class HrViews {
    private HrViews() {}

    /** What a viewer may see of one employee. DIRECTORY: everyone. PERSONAL: a manager above the person. FULL: HR administrators and the person themselves. */
    public enum Tier { DIRECTORY, PERSONAL, FULL;
        public boolean atLeast(Tier t) { return ordinal() >= t.ordinal(); } }

    public interface Names {
        String department(String id);
        String designation(String id);
        String employee(String id);
    }

    public static Map<String, Object> employee(HrEmployee e, Tier tier, Names n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("employeeNumber", e.getEmployeeNumber());
        m.put("firstName", e.getFirstName());
        m.put("lastName", e.getLastName());
        m.put("name", (e.getFirstName() + " " + e.getLastName()).trim());
        m.put("workEmail", e.getWorkEmail());
        m.put("departmentId", e.getDepartmentId());
        m.put("department", n.department(e.getDepartmentId()));
        m.put("designationId", e.getDesignationId());
        m.put("designation", n.designation(e.getDesignationId()));
        m.put("managerId", e.getManagerId());
        m.put("manager", n.employee(e.getManagerId()));
        m.put("employmentType", e.getEmploymentType());
        m.put("status", e.getStatus());
        m.put("location", e.getLocation());
        m.put("country", e.getCountry());
        m.put("joinDate", e.getJoinDate());
        m.put("tier", tier.name());
        if (tier.atLeast(Tier.PERSONAL)) {
            m.put("dateOfBirth", e.getDateOfBirth());
            m.put("personalPhone", e.getPersonalPhone());
            m.put("address", e.getAddress());
            m.put("emergencyContactName", e.getEmergencyContactName());
            m.put("emergencyContactPhone", e.getEmergencyContactPhone());
            m.put("probationEndDate", e.getProbationEndDate());
            m.put("confirmedOn", e.getConfirmedOn());
            m.put("exitDate", e.getExitDate());
        }
        if (tier.atLeast(Tier.FULL)) {
            m.put("nationalId", e.getNationalId());
            m.put("exitReason", e.getExitReason()); m.put("exitDisciplinaryId", e.getExitDisciplinaryId());
        }
        return m;
    }

    /** The few fields shown on the org chart: no contact details at all. */
    public static Map<String, Object> chartNode(HrEmployee e, Names n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("name", (e.getFirstName() + " " + e.getLastName()).trim());
        m.put("title", n.designation(e.getDesignationId()));
        m.put("department", n.department(e.getDepartmentId()));
        m.put("status", e.getStatus());
        return m;
    }
}
