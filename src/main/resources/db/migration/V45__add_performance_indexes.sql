-- Migration V45: Add missing B-Tree, Composite & Partial Indexes for GET query performance

-- 1. Bảng ticket (đã tạo lại ở V8 nhưng thiếu các index lọc & sắp xếp cốt lõi)
CREATE INDEX IF NOT EXISTS idx_ticket_status_created_at ON "ticket" (status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ticket_created_at_desc ON "ticket" (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ticket_user_id_created_at ON "ticket" (user_id, created_at DESC);

-- 2. Bảng ticket_step (truy vấn nóng ở Admin/Manager/Staff/Workflow/Deadline Monitor)
CREATE INDEX IF NOT EXISTS idx_ticket_step_ticket_id ON "ticket_step" (ticket_id) WHERE is_deleted = false;
CREATE INDEX IF NOT EXISTS idx_ticket_step_assignee_status ON "ticket_step" (assignee_id, assignment_status) WHERE is_deleted = false;
CREATE INDEX IF NOT EXISTS idx_ticket_step_active_deadline ON "ticket_step" (deadline) WHERE is_deleted = false AND deadline IS NOT NULL;

-- 3. Bảng ticket_subcategory (V24 mới đánh index trên sub_category_id, thiếu ticket_id)
CREATE INDEX IF NOT EXISTS idx_ticket_subcategory_ticket_id ON "ticket_subcategory" (ticket_id);

-- 4. Bảng routing_rule (trang Cài đặt & Auto-Routing Engine)
CREATE INDEX IF NOT EXISTS idx_routing_rule_active_cat_dept ON "routing_rule" (category_id, department_id) WHERE is_deleted = false;
CREATE INDEX IF NOT EXISTS idx_routing_rule_active_dept ON "routing_rule" (department_id) WHERE is_deleted = false;

-- 5. Bảng sub_category & step (dropdown & quy trình xử lý)
CREATE INDEX IF NOT EXISTS idx_sub_category_cat_active ON "sub_category" (category_id, is_active) WHERE is_deleted = false;
CREATE INDEX IF NOT EXISTS idx_step_sub_category_active ON "step" (sub_category_id) WHERE is_deleted = false;

-- 6. Bảng report_image, ticket_history, ticket_vote (hydration & duplicate/upvote checks)
CREATE INDEX IF NOT EXISTS idx_report_image_ticket_created ON "report_image" (ticket_id, created_at ASC);
CREATE INDEX IF NOT EXISTS idx_ticket_history_ticket_created ON "ticket_history" (ticket_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ticket_vote_ticket_id ON "ticket_vote" (ticket_id);
CREATE INDEX IF NOT EXISTS idx_ticket_vote_user_created ON "ticket_vote" (user_id, created_at DESC);

-- 7. Bảng ticket_assessment (SOS & Manual Review dashboard/filters)
CREATE INDEX IF NOT EXISTS idx_ticket_assessment_life_threatening ON "ticket_assessment" (ticket_id) WHERE is_life_threatening = true;
CREATE INDEX IF NOT EXISTS idx_ticket_assessment_manual_review ON "ticket_assessment" (ticket_id) WHERE needs_manual_review = true;

-- 8. Bảng user_account & department
CREATE INDEX IF NOT EXISTS idx_user_account_active_status ON "user_account" (status) WHERE is_deleted = false;
CREATE INDEX IF NOT EXISTS idx_department_is_deleted ON "department" (is_deleted);

-- 9. Bảng staff_deadline_violation (V42 đã có index (staff_id, deadline DESC), bổ sung index FK ticket_id)
CREATE INDEX IF NOT EXISTS idx_staff_deadline_violation_ticket_id ON "staff_deadline_violation" (ticket_id);

