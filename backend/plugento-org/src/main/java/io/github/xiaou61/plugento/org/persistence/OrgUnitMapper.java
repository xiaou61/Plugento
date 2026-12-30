package io.github.xiaou61.plugento.org.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface OrgUnitMapper {

    String COLS = "id, workspace_id, external_id, name, parent_id, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM org_units WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<OrgUnitRow> list(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM org_units WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<OrgUnitRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM org_units WHERE workspace_id = #{workspaceId} AND external_id = #{externalId}")
    Optional<OrgUnitRow> findByExternalId(@Param("workspaceId") long workspaceId,
            @Param("externalId") String externalId);

    @Insert("""
            INSERT INTO org_units (workspace_id, external_id, name, parent_id, created_at, updated_at)
            VALUES (#{workspaceId}, #{externalId}, #{name}, #{parentId}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OrgUnitRow row);

    @Update("""
            UPDATE org_units SET external_id = #{externalId}, name = #{name}, parent_id = #{parentId},
                   updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(OrgUnitRow row);

    @Delete("DELETE FROM org_units WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT COUNT(*) FROM org_unit_members WHERE org_unit_id = #{unitId}")
    int memberCount(@Param("unitId") long unitId);

    @Select("SELECT user_id FROM org_unit_members WHERE org_unit_id = #{unitId} ORDER BY id ASC")
    List<Long> listMemberIds(@Param("unitId") long unitId);

    @Select("SELECT user_id FROM org_unit_members WHERE org_unit_id = #{unitId} AND user_id = #{userId} LIMIT 1")
    Optional<Long> findMember(@Param("unitId") long unitId, @Param("userId") long userId);

    @Select("SELECT m.org_unit_id FROM org_unit_members m JOIN org_units u ON u.id = m.org_unit_id "
            + "WHERE u.workspace_id = #{workspaceId} AND m.user_id = #{userId} ORDER BY m.org_unit_id ASC")
    List<Long> listUnitIdsByUser(@Param("workspaceId") long workspaceId, @Param("userId") long userId);

    @Insert(value = "INSERT IGNORE INTO org_unit_members (workspace_id, org_unit_id, user_id, created_at) "
            + "VALUES (#{workspaceId}, #{unitId}, #{userId}, #{createdAt})", databaseId = "mysql")
    @Insert(value = "INSERT INTO org_unit_members (workspace_id, org_unit_id, user_id, created_at) "
            + "VALUES (#{workspaceId}, #{unitId}, #{userId}, #{createdAt}) ON CONFLICT DO NOTHING",
            databaseId = "postgres")
    int insertMember(@Param("workspaceId") long workspaceId, @Param("unitId") long unitId,
            @Param("userId") long userId, @Param("createdAt") java.time.Instant createdAt);

    @Delete("DELETE FROM org_unit_members WHERE org_unit_id = #{unitId} AND user_id = #{userId}")
    int deleteMember(@Param("unitId") long unitId, @Param("userId") long userId);

    @Delete("DELETE FROM org_unit_members WHERE org_unit_id = #{unitId}")
    int deleteMembers(@Param("unitId") long unitId);
}
