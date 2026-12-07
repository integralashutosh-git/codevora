import { createRef } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { api } from "@/lib/api";
import { PreviewPanel } from "./PreviewPanel";

function panel(projectId: string) {
  return <PreviewPanel key={projectId} projectId={projectId} canDeploy iframeRef={createRef<HTMLIFrameElement>()}
    runtimeError={null} onDismiss={() => {}} onFix={() => {}} />;
}

afterEach(() => {
  localStorage.clear();
  vi.restoreAllMocks();
});

it("restores a deployed preview only for the project that owns it", async () => {
  const previewUrl = "https://project-1.preview.test";
  vi.spyOn(api, "deploy").mockResolvedValue({ previewUrl });
  const { rerender } = render(panel("1"));
  fireEvent.click(screen.getByRole("button", { name: "Run Preview" }));
  expect(await screen.findByTitle("Preview")).toHaveAttribute("src", previewUrl);
  rerender(panel("2"));
  expect(screen.queryByTitle("Preview")).toBeNull();
  rerender(panel("1"));
  expect(screen.getByTitle("Preview")).toHaveAttribute("src", previewUrl);
});

it("refreshes the mounted preview frame", () => {
  localStorage.setItem("preview_url_1", "https://project-1.preview.test");
  render(panel("1"));
  const frame = screen.getByTitle("Preview");
  fireEvent.click(screen.getByRole("button", { name: "Refresh preview" }));
  expect(screen.getByTitle("Preview")).not.toBe(frame);
  expect(screen.getByTitle("Preview")).toHaveAttribute("src", frame.getAttribute("src"));
});
