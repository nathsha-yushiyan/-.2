package com.machining.aps.auth;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AppUserMapper {
    String SELECT_COLUMNS = """
            SELECT id, username, password_hash, display_name, role, person_code,
                   active, must_change_password, created_at, updated_at
            FROM app_user
            """;

    @Select(SELECT_COLUMNS + " WHERE username = #{username}")
    AppUser findByUsername(@Param("username") String username);

    @Select(SELECT_COLUMNS + " WHERE id = #{id}")
    AppUser findById(@Param("id") long id);

    @Select("SELECT COUNT(*) FROM app_user WHERE username = #{username}")
    int countByUsername(@Param("username") String username);

    @Select("SELECT COUNT(*) FROM app_user WHERE role = 'ADMIN' AND active = 1")
    int countActiveAdmins();

    @Select("SELECT data_scope FROM app_user WHERE id = #{id}")
    String findDataScope(@Param("id") long id);

    @Insert("""
            INSERT INTO app_user (username, password_hash, display_name, role, person_code,
                                  data_scope, active)
            VALUES (#{username}, #{passwordHash}, #{displayName}, #{role}, #{personCode},
                    CASE WHEN #{role} = 'OPERATOR' THEN 'SELF' ELSE 'ALL' END, 1)
            """)
    int insert(@Param("username") String username,
               @Param("passwordHash") String passwordHash,
               @Param("displayName") String displayName,
               @Param("role") String role,
               @Param("personCode") String personCode);

    @Insert("""
            INSERT INTO app_user (username, password_hash, display_name, role, person_code,
                                  data_scope, active, must_change_password)
            VALUES (#{username}, #{passwordHash}, #{displayName}, #{role}, #{personCode},
                    CASE WHEN #{role} = 'OPERATOR' THEN 'SELF' ELSE 'ALL' END, 1,
                    #{mustChangePassword})
            """)
    int insertWithFlag(@Param("username") String username,
                       @Param("passwordHash") String passwordHash,
                       @Param("displayName") String displayName,
                       @Param("role") String role,
                       @Param("personCode") String personCode,
                       @Param("mustChangePassword") boolean mustChangePassword);

    @Update("""
            UPDATE app_user
            SET password_hash = #{passwordHash}, must_change_password = 0
            WHERE id = #{id}
            """)
    int updatePassword(@Param("id") long id, @Param("passwordHash") String passwordHash);

    @Select("SELECT COUNT(*) FROM person WHERE code = #{personCode}")
    int countPerson(@Param("personCode") String personCode);

    @Select(SELECT_COLUMNS + " ORDER BY id")
    List<AppUser> findAll();

    @Update("""
            UPDATE app_user
            SET display_name = #{displayName}, role = #{role},
                person_code = #{personCode}, active = #{active}
            WHERE id = #{id}
            """)
    int updateProfile(@Param("id") long id,
                      @Param("displayName") String displayName,
                      @Param("role") String role,
                      @Param("personCode") String personCode,
                      @Param("active") boolean active);

    @Update("UPDATE app_user SET data_scope = #{dataScope} WHERE id = #{id}")
    int updateDataScope(@Param("id") long id, @Param("dataScope") String dataScope);
}
