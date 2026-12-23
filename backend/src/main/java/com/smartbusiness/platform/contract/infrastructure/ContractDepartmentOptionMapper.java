package com.smartbusiness.platform.contract.infrastructure;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** Read boundary for the fixed contract department catalogue. */
@Mapper
public interface ContractDepartmentOptionMapper {

    @Select("""
            SELECT id, label
            FROM contract_department_option
            WHERE active = TRUE
            ORDER BY sort_order, id
            """)
    List<DepartmentOptionRow> findActive();

    @Select("""
            SELECT COUNT(*)
            FROM contract_department_option
            WHERE id = #{id} AND active = TRUE
            """)
    int countActiveById(@Param("id") String id);

    record DepartmentOptionRow(String id, String label) {
    }
}
