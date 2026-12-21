// These IDs are fixed for the existing team and project, regardless of the team's display key.
export const team = "e6c62af4-bd24-45fc-9e6c-285cbe84b398";
export const project = "a4a97d51-5cc5-4b9c-9046-33e9799bad4f";

const lookup = `query ReportMirror($url: String!) {
  attachmentsForURL(url: $url, first: 2) {
    nodes { url issue { id team { id } project { id } labels(first: 50) { nodes { name } } } }
  }
}`;
const assign = `mutation RouteReport($id: String!, $project: String!) {
  issueUpdate(id: $id, input: { projectId: $project }) {
    success issue { id team { id } project { id } }
  }
}`;

export function router(env, request = fetch) {
  const { RAILWAY_ENVIRONMENT_NAME: environment, LINEAR_API_KEY: key } = env;
  if (!["staging", "production"].includes(environment) || !key?.trim())
    throw new Error("Missing project router configuration");
  const repo = environment === "staging" ? "twidget-reports-staging" : "twidget";

  async function graphql(query, variables) {
    const response = await request("https://api.linear.app/graphql", {
      method: "POST", redirect: "error", signal: AbortSignal.timeout(8000),
      headers: { Authorization: key, "Content-Type": "application/json" },
      body: JSON.stringify({ query, variables }),
    });
    if (!response.ok) throw new Error("Linear request failed");
    const { data, errors } = await response.json();
    if (errors?.length || !data) throw new Error("Linear returned errors");
    return data;
  }

  return async number => {
    if (!Number.isSafeInteger(number) || number < 1) throw new Error("Invalid issue number");
    const url = "https://github.com/thatjoshguy67/" + repo + "/issues/" + number;
    const { attachmentsForURL: { nodes } } = await graphql(lookup, { url });
    if (!nodes.length) return "waiting";
    const issue = nodes[0].issue;
    if (nodes.length !== 1 || nodes[0].url !== url || !issue?.id || issue.team?.id !== team)
      return "conflict";
    // Respect a human's assignment, including when retrying a lost mutation response.
    if (issue.project) return issue.project.id === project ? "assigned" : "conflict";
    if (!issue.labels.nodes.some(l => l.name === "user-report")) return "waiting";
    const { issueUpdate } = await graphql(assign, { id: issue.id, project });
    const saved = issueUpdate.issue;
    if (!issueUpdate.success || saved?.id !== issue.id || saved.team?.id !== team || saved.project?.id !== project)
      throw new Error("Project assignment unconfirmed");
    return "assigned";
  };
}
