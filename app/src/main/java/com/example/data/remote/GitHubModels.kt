package com.example.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class GitHubUser(
    val login: String,
    val name: String? = null,
    @Json(name = "avatar_url") val avatarUrl: String? = null,
    @Json(name = "public_repos") val publicRepos: Int = 0,
    @Json(name = "html_url") val htmlUrl: String = "",
)

@JsonClass(generateAdapter = true)
data class CreateRepoRequest(
    val name: String,
    val description: String,
    @Json(name = "private") val isPrivate: Boolean = false,
    @Json(name = "auto_init") val autoInit: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class GitHubRepo(
    val id: Long,
    val name: String,
    @Json(name = "full_name") val fullName: String,
    val description: String? = null,
    @Json(name = "private") val isPrivate: Boolean = false,
    @Json(name = "html_url") val htmlUrl: String = "",
    @Json(name = "default_branch") val defaultBranch: String? = "main",
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "updated_at") val updatedAt: String? = null,
    val language: String? = null,
    val size: Int = 0,
    val owner: RepoOwner? = null,
)

@JsonClass(generateAdapter = true)
data class RepoOwner(
    val login: String,
)

@JsonClass(generateAdapter = true)
data class GitRefResponse(
    val ref: String,
    @Json(name = "object") val gitObject: GitObject,
)

@JsonClass(generateAdapter = true)
data class GitObject(
    val sha: String,
    val type: String,
)

@JsonClass(generateAdapter = true)
data class GitCommitResponse(
    val sha: String,
    val tree: GitTreeRef,
)

@JsonClass(generateAdapter = true)
data class GitTreeRef(
    val sha: String,
)

@JsonClass(generateAdapter = true)
data class CreateBlobRequest(
    val content: String,
    val encoding: String,
)

@JsonClass(generateAdapter = true)
data class CreateBlobResponse(
    val sha: String,
)

@JsonClass(generateAdapter = true)
data class CreateTreeRequest(
    @Json(name = "base_tree") val baseTree: String,
    val tree: List<TreeEntry>,
)

@JsonClass(generateAdapter = true)
data class TreeEntry(
    val path: String,
    val mode: String = "100644",
    val type: String = "blob",
    val sha: String,
)

@JsonClass(generateAdapter = true)
data class CreateTreeResponse(
    val sha: String,
)

@JsonClass(generateAdapter = true)
data class CreateCommitRequest(
    val message: String,
    val tree: String,
    val parents: List<String>,
)

@JsonClass(generateAdapter = true)
data class CreateCommitResponse(
    val sha: String,
)

@JsonClass(generateAdapter = true)
data class UpdateRefRequest(
    val sha: String,
    val force: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class PutFileContentRequest(
    val message: String,
    val content: String,
    val branch: String? = null,
    val sha: String? = null,
)

@JsonClass(generateAdapter = true)
data class GitContentFileResponse(
    val sha: String? = null,
)

@JsonClass(generateAdapter = true)
data class PutFileContentResponse(
    val content: GitContentFileResponse? = null,
    val commit: GitTreeRef? = null,
)

@JsonClass(generateAdapter = true)
data class ActionsPublicKeyResponse(
    @Json(name = "key_id") val keyId: String,
    val key: String,
)

@JsonClass(generateAdapter = true)
data class PutActionsSecretRequest(
    @Json(name = "encrypted_value") val encryptedValue: String,
    @Json(name = "key_id") val keyId: String,
)

@JsonClass(generateAdapter = true)
data class WorkflowRunsResponse(
    @Json(name = "total_count") val totalCount: Int,
    @Json(name = "workflow_runs") val workflowRuns: List<WorkflowRun>,
)

@JsonClass(generateAdapter = true)
data class WorkflowRun(
    val id: Long,
    val name: String? = null,
    val status: String? = null,
    val conclusion: String? = null,
    @Json(name = "head_sha") val headSha: String? = null,
    @Json(name = "html_url") val htmlUrl: String = "",
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "run_started_at") val runStartedAt: String? = null,
    @Json(name = "updated_at") val updatedAt: String? = null,
    @Json(name = "run_number") val runNumber: Int = 1,
)

@JsonClass(generateAdapter = true)
data class WorkflowJobsResponse(
    @Json(name = "total_count") val totalCount: Int,
    val jobs: List<WorkflowJob>,
)

@JsonClass(generateAdapter = true)
data class WorkflowJob(
    val id: Long,
    val name: String,
    val status: String? = null,
    val conclusion: String? = null,
    @Json(name = "started_at") val startedAt: String? = null,
    @Json(name = "completed_at") val completedAt: String? = null,
    val steps: List<WorkflowStep>? = null,
)

@JsonClass(generateAdapter = true)
data class WorkflowStep(
    val name: String,
    val status: String? = null,
    val conclusion: String? = null,
    val number: Int = 0,
)

@JsonClass(generateAdapter = true)
data class ArtifactsResponse(
    @Json(name = "total_count") val totalCount: Int,
    val artifacts: List<WorkflowArtifact>,
)

@JsonClass(generateAdapter = true)
data class WorkflowArtifact(
    val id: Long,
    val name: String,
    @Json(name = "size_in_bytes") val sizeInBytes: Long = 0,
    @Json(name = "archive_download_url") val archiveDownloadUrl: String,
    val expired: Boolean = false,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "expires_at") val expiresAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubBranch(
    val name: String,
    @Json(name = "protected") val isProtected: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflow(
    val id: Long,
    val name: String,
    val path: String,
    val state: String? = null,
)

@JsonClass(generateAdapter = true)
data class WorkflowsListResponse(
    @Json(name = "total_count") val totalCount: Int = 0,
    val workflows: List<GitHubWorkflow> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class WorkflowDispatchRequest(
    val ref: String,
    val inputs: Map<String, String> = emptyMap(),
)

@JsonClass(generateAdapter = true)
data class GitHubApiError(
    val message: String? = null,
)
