package com.smartbusiness.platform.contract;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.contract.application.ContractSheetQuery.ContractSort;
import com.smartbusiness.platform.contract.infrastructure.ContractMapper;
import com.smartbusiness.platform.contract.infrastructure.ContractQueryParameters;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ContractLibraryMapperTest {

    @Test
    void bindsLiteralSearchAndAnExactLongCursorForAllYearPaging() throws Exception {
        Configuration configuration = new Configuration();
        configuration.addMapper(ContractMapper.class);
        MappedStatement statement = configuration.getMappedStatement(ContractMapper.class.getName() + ".selectContracts");
        long groupSerial = 9_007_199_254_740_993L;
        String id = UUID.randomUUID().toString();
        String literal = "LIB%_";
        ContractQueryParameters parameters = ContractQueryParameters.forLibrary(null, List.of(),
                new ContractSort(ContractSort.Field.GROUP_SERIAL, ContractSort.Direction.DESC),
                groupSerial, id, 51, DataScopeContext.all(), false, literal, literal);

        BoundSql sql = statement.getBoundSql(parameters);
        assertFalse(sql.getSql().contains("c.fiscal_year ="));
        assertFalse(sql.getSql().contains(literal));
        assertTrue(sql.getSql().contains("LOCATE(LOWER(?), LOWER(c.name))"));
        assertTrue(sql.getSql().contains("LOCATE(?, c.contract_number_normalized)"));
        assertTrue(sql.getSql().contains("ORDER BY c.group_serial DESC, c.id DESC"));

        PreparedStatement preparedStatement = mock(PreparedStatement.class);
        configuration.newParameterHandler(statement, parameters, sql).setParameters(preparedStatement);
        verify(preparedStatement).setString(1, literal);
        verify(preparedStatement).setString(2, literal);
        verify(preparedStatement).setLong(3, groupSerial);
        verify(preparedStatement).setLong(4, groupSerial);
        verify(preparedStatement).setString(5, id);
        verify(preparedStatement).setInt(6, 51);
    }
}
