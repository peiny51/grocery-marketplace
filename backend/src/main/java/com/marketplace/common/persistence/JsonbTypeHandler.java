package com.marketplace.common.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/** Converts Jackson JSON trees to and from PostgreSQL JSONB values. */
public class JsonbTypeHandler extends BaseTypeHandler<JsonNode> {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Binds the JSON text as a PostgreSQL value whose type is inferred from the target column. */
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, JsonNode value, JdbcType jdbcType)
            throws SQLException {
        statement.setObject(index, value.toString(), Types.OTHER);
    }

    /** Reads a JSONB result by column name. */
    @Override
    public JsonNode getNullableResult(ResultSet result, String column) throws SQLException {
        return parse(result.getString(column));
    }

    /** Reads a JSONB result by column position. */
    @Override
    public JsonNode getNullableResult(ResultSet result, int index) throws SQLException {
        return parse(result.getString(index));
    }

    /** Reads a JSONB output parameter by position. */
    @Override
    public JsonNode getNullableResult(CallableStatement statement, int index) throws SQLException {
        return parse(statement.getString(index));
    }

    /** Parses database JSON, preserving SQL null and reporting unexpected invalid data. */
    private JsonNode parse(String value) throws SQLException {
        if (value == null) return null;
        try {
            return JSON.readTree(value);
        } catch (JsonProcessingException exception) {
            throw new SQLException("Could not read JSONB value.", exception);
        }
    }
}
