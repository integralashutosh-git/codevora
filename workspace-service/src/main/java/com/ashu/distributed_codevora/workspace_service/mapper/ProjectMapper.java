package com.ashu.distributed_codevora.workspace_service.mapper;

import com.ashu.distributed_codevora.common_lib.enums.ProjectRole;
import com.ashu.distributed_codevora.workspace_service.dto.project.ProjectResponse;
import com.ashu.distributed_codevora.workspace_service.dto.project.ProjectSummaryResponse;
import com.ashu.distributed_codevora.workspace_service.entity.Project;
import org.mapstruct.Mapper;

import java.util.List;

@Mapper(componentModel = "spring")
public interface ProjectMapper {

    ProjectResponse toProjectResponse(Project project);

    ProjectSummaryResponse toProjectSummaryResponse(Project project, ProjectRole role);

    List<ProjectSummaryResponse> toListOfProjectSummaryResponse(List<Project> projects);

}
