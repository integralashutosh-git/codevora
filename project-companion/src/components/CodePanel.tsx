import { useState, useEffect, useCallback, useMemo } from "react";
import { FileTree } from "./FileTree";
import { CodeEditor } from "./CodeEditor";
import { FileTabs } from "./FileTabs";
import { api, buildFileTree, OPEN_TABS_KEY, ACTIVE_TAB_KEY } from "@/lib/api";

interface CodePanelProps {
  projectId: string;
  updatedFiles: Map<string, string>;
}

// Storage key helpers
const getTabsKey = (projectId: string) => `${OPEN_TABS_KEY}_${projectId}`;
const getActiveTabKey = (projectId: string) => `${ACTIVE_TAB_KEY}_${projectId}`;

export function CodePanel({ projectId, updatedFiles }: CodePanelProps) {
  const [storedPaths, setStoredPaths] = useState<{ path: string }[]>([]);
  const files = useMemo(() => buildFileTree([
    ...storedPaths, ...Array.from(updatedFiles.keys(), path => ({ path })),
  ]), [storedPaths, updatedFiles]);
  const [openTabs, setOpenTabs] = useState<string[]>(() => {
    try {
      const tabs = JSON.parse(localStorage.getItem(getTabsKey(projectId)) || "[]");
      return Array.isArray(tabs) ? tabs.filter(path => typeof path === "string") : [];
    } catch {
      return [];
    }
  });
  const [activeTab, setActiveTab] = useState<string | null>(() => {
    const saved = localStorage.getItem(getActiveTabKey(projectId));
    return saved && openTabs.includes(saved) ? saved : openTabs[0] ?? null;
  });
  const [fileContent, setFileContent] = useState<string>("");
  const [isLoadingTree, setIsLoadingTree] = useState(true);
  const [isLoadingFile, setIsLoadingFile] = useState(false);

  // Save tabs to localStorage whenever they change
  useEffect(() => {
    if (openTabs.length > 0) {
      localStorage.setItem(getTabsKey(projectId), JSON.stringify(openTabs));
    } else {
      localStorage.removeItem(getTabsKey(projectId));
    }
  }, [openTabs, projectId]);

  // Save active tab to localStorage
  useEffect(() => {
    if (activeTab) {
      localStorage.setItem(getActiveTabKey(projectId), activeTab);
    } else {
      localStorage.removeItem(getActiveTabKey(projectId));
    }
  }, [activeTab, projectId]);

  // Load file tree
  useEffect(() => {
    let active = true;
    const loadFiles = async () => {
      setIsLoadingTree(true);
      try {
        const paths = await api.getFilePaths(projectId);
        if (!active) return;
        setStoredPaths(paths);

        // If no tabs are open, default to pages/Index.tsx
        if (!localStorage.getItem(getTabsKey(projectId))) {
          const defaultPaths = ["src/pages/Index.tsx", "pages/Index.tsx"];

          for (const defaultPath of defaultPaths) {
            if (paths.some(file => file.path === defaultPath)) {
              setOpenTabs([defaultPath]);
              setActiveTab(defaultPath);
              break;
            }
          }
        }
      } catch (error) {
        console.error("Failed to load files:", error);
      } finally {
        if (active) setIsLoadingTree(false);
      }
    };

    loadFiles();
    return () => { active = false; };
  }, [projectId]);

  // Load file content when active tab changes
  useEffect(() => {
    let active = true;
    if (!activeTab) {
      setIsLoadingFile(false);
      setFileContent("");
      return;
    }

    // Check if we have an updated version from streaming
    if (updatedFiles.has(activeTab)) {
      setIsLoadingFile(false);
      setFileContent(updatedFiles.get(activeTab)!);
      return;
    }

    const loadContent = async () => {
      setIsLoadingFile(true);

      try {
        const content = await api.getFileContent(projectId, activeTab);

        if (active) setFileContent(content);
      } catch (error) {
        console.error("Failed to load file:", error);
        if (active) setFileContent("// Error loading file");
      } finally {
        if (active) setIsLoadingFile(false);
      }
    };

    loadContent();
    return () => { active = false; };
  }, [projectId, activeTab, updatedFiles]);

  const handleSelectFile = useCallback(
    (path: string) => {
      if (!openTabs.includes(path)) {
        setOpenTabs((prev) => [...prev, path]);
      }
      setActiveTab(path);
    },
    [openTabs]
  );

  const handleCloseTab = useCallback(
    (path: string) => {
      setOpenTabs((prev) => {
        const newTabs = prev.filter((t) => t !== path);

        if (activeTab === path) {
          const closingIndex = prev.indexOf(path);
          const newActiveIndex = Math.min(closingIndex, newTabs.length - 1);
          setActiveTab(newTabs[newActiveIndex] || null);
        }

        return newTabs;
      });
    },
    [activeTab]
  );

  const handleSelectTab = useCallback((path: string) => {
    setActiveTab(path);
  }, []);

  return (
    <div className="flex h-full">
      {/* File Tree */}
      <div className="w-56 shrink-0 border-r border-border/50 overflow-y-auto bg-panel">
        <div className="panel-header">
          <span className="text-sm font-medium">Files</span>
        </div>

        <FileTree
          files={files}
          selectedPath={activeTab}
          onSelectFile={handleSelectFile}
          isLoading={isLoadingTree}
        />
      </div>

      {/* Code Editor */}
      <div className="flex-1 flex flex-col min-w-0">
        <FileTabs
          openTabs={openTabs}
          activeTab={activeTab}
          onSelectTab={handleSelectTab}
          onCloseTab={handleCloseTab}
        />

        <div className="flex-1 overflow-hidden">
          <CodeEditor
            content={fileContent}
            filePath={activeTab}
            isLoading={isLoadingFile}
          />
        </div>
      </div>
    </div>
  );
}