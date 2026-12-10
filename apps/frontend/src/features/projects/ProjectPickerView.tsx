"use client";

import { ArrowRightOutlined, FolderOpenOutlined } from "@ant-design/icons";
import { Button, Card, Empty, Flex, List, Tag, Typography } from "antd";
import Link from "next/link";
import { useTranslations } from "next-intl";

import { PageHeader } from "@/components/PageHeader";
import { brandColors } from "@/theme/themeConfig";

import type { Project } from "./types";

/** Entry point of a per-project feature from the navigation: pick the project to open. */
export function ProjectPickerView({
  projects,
  title,
  path,
}: Readonly<{ projects: Project[]; title: string; path: "qna" | "reports" }>) {
  const t = useTranslations("picker");
  return (
    <>
      <PageHeader title={title} />
      <Card className="inpartner-surface-card">
        {projects.length === 0 ? (
          <Empty description={t("noProjects")} />
        ) : (
          <List
            header={
              <Typography.Text strong style={{ color: brandColors.navy }}>
                {t("chooseProject")}
              </Typography.Text>
            }
            dataSource={projects}
            renderItem={(p) => (
              <List.Item
                actions={[
                  <Link key="open" href={`/projects/${p.id}/${path}`}>
                    <Button type="primary" size="small" icon={<ArrowRightOutlined />} iconPosition="end">
                      {t("open")}
                    </Button>
                  </Link>,
                ]}
              >
                <List.Item.Meta
                  avatar={
                    <span
                      className="inpartner-kpi-icon"
                      style={{ background: brandColors.primaryTint, color: brandColors.primary }}
                    >
                      <FolderOpenOutlined />
                    </span>
                  }
                  title={
                    <Flex align="center" gap={8} wrap>
                      <Tag
                        style={{
                          margin: 0,
                          background: brandColors.primaryTint,
                          color: brandColors.primaryDark,
                          borderColor: brandColors.border,
                        }}
                      >
                        {p.code}
                      </Tag>
                      <Typography.Text strong style={{ color: brandColors.navy }}>
                        {p.name}
                      </Typography.Text>
                    </Flex>
                  }
                  description={p.targetName ?? undefined}
                />
              </List.Item>
            )}
          />
        )}
      </Card>
    </>
  );
}
