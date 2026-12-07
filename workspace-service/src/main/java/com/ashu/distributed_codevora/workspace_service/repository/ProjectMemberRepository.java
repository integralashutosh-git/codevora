package com.ashu.distributed_codevora.workspace_service.repository;

import com.ashu.distributed_codevora.common_lib.enums.ProjectRole;
import com.ashu.distributed_codevora.workspace_service.entity.ProjectMember;
import com.ashu.distributed_codevora.workspace_service.entity.ProjectMemberId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProjectMemberRepository extends JpaRepository<ProjectMember, ProjectMemberId> {

    List<ProjectMember> findByIdProjectId(Long projectId);

    @Query("""
            SELECT pm.projectRole FROM ProjectMember pm
            WHERE pm.id.projectId = :projectId AND pm.id.userId = :userId AND pm.project.deletedAt IS NULL
            """)
    Optional<ProjectRole> findRoleByProjectIdAndUserId(@Param("projectId") Long projectId,
                                                       @Param("userId") Long userId);


    @Query("""
            SELECT COUNT(pm) FROM ProjectMember pm
            WHERE pm.id.userId = :userId AND pm.projectRole = 'OWNER' AND pm.project.deletedAt IS NULL
            """)
    int countProjectOwnedByUser(@Param("userId") Long userId);
}
