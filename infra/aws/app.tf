locals {
  scheme = var.certificate_arn == "" ? "http" : "https"
  origin = var.public_origin != "" ? var.public_origin : "${local.scheme}://${aws_lb.procureiq.dns_name}"
  secret = aws_secretsmanager_secret.app.arn
}

# ---- image ----------------------------------------------------------------------------------------

resource "aws_ecr_repository" "procureiq" {
  name                 = "procureiq"
  image_tag_mutability = "MUTABLE"
  force_delete         = true

  image_scanning_configuration {
    scan_on_push = true
  }
}

# ---- IAM: the execution role pulls the image, writes logs and reads the one secret -----------------

data "aws_iam_policy_document" "ecs_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "execution" {
  name               = "procureiq-ecs-execution"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume.json
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role_policy" "read_secret" {
  name = "read-procureiq-secret"
  role = aws_iam_role.execution.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["secretsmanager:GetSecretValue"]
      Resource = local.secret
    }]
  })
}

# ---- ECS Fargate ----------------------------------------------------------------------------------

resource "aws_cloudwatch_log_group" "procureiq" {
  name              = "/ecs/procureiq"
  retention_in_days = 7
}

resource "aws_ecs_cluster" "procureiq" {
  name = "procureiq"
}

resource "aws_ecs_task_definition" "procureiq" {
  family                   = "procureiq"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.task_cpu
  memory                   = var.task_memory
  execution_role_arn       = aws_iam_role.execution.arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "X86_64"
  }

  container_definitions = jsonencode([{
    name         = "app"
    image        = "${aws_ecr_repository.procureiq.repository_url}:${var.app_image_tag}"
    essential    = true
    portMappings = [{ containerPort = 8080, protocol = "tcp" }]

    environment = [
      { name = "SPRING_PROFILES_ACTIVE", value = "postgres" },
      { name = "PROCUREIQ_DB_HOST", value = aws_db_instance.procureiq.address },
      { name = "PROCUREIQ_DB_USER", value = aws_db_instance.procureiq.username },
      { name = "PROCUREIQ_ALLOW_DEMO_TOKENS", value = "false" },
      { name = "PROCUREIQ_ALLOWED_ORIGINS", value = local.origin },
      { name = "PROCUREIQ_LLM_PROVIDER", value = "openai" },
      { name = "PROCUREIQ_LLM_BASE_URL", value = var.llm_base_url },
      { name = "PROCUREIQ_LLM_MODEL", value = var.llm_model },
      { name = "PROCUREIQ_EMBED_BASE_URL", value = var.embedding_base_url },
      { name = "PROCUREIQ_EMBED_MODEL", value = var.embedding_model },
      { name = "PROCUREIQ_EMBED_TASK_PREFIXES", value = "false" },
      { name = "PROCUREIQ_EMBED_REQUEST_DIMENSIONS", value = "true" },
    ]

    secrets = concat(
      [
        { name = "PROCUREIQ_DB_PASSWORD", valueFrom = "${local.secret}:DB_PASSWORD::" },
        { name = "PROCUREIQ_LLM_API_KEY", valueFrom = "${local.secret}:LLM_API_KEY::" },
        { name = "PROCUREIQ_EMBED_API_KEY", valueFrom = "${local.secret}:EMBED_API_KEY::" },
      ],
      [for k, _ in local.users : { name = "PROCUREIQ_TOKEN_${k}", valueFrom = "${local.secret}:TOKEN_${k}::" }]
    )

    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.procureiq.name
        awslogs-region        = var.region
        awslogs-stream-prefix = "app"
      }
    }
  }])

  depends_on = [aws_secretsmanager_secret_version.app]
}

resource "aws_ecs_service" "procureiq" {
  name            = "procureiq"
  cluster         = aws_ecs_cluster.procureiq.id
  task_definition = aws_ecs_task_definition.procureiq.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  # Spring Boot plus the first policy ingestion take a while; don't kill the task before it is up.
  health_check_grace_period_seconds = 180

  network_configuration {
    subnets          = data.aws_subnets.default.ids
    security_groups  = [aws_security_group.app.id]
    assign_public_ip = true
  }

  load_balancer {
    target_group_arn = aws_lb_target_group.app.arn
    container_name   = "app"
    container_port   = 8080
  }

  depends_on = [aws_lb_listener.http]
}

# ---- load balancer --------------------------------------------------------------------------------

resource "aws_lb" "procureiq" {
  name               = "procureiq"
  load_balancer_type = "application"
  security_groups    = [aws_security_group.alb.id]
  subnets            = data.aws_subnets.default.ids
}

resource "aws_lb_target_group" "app" {
  name        = "procureiq-app"
  port        = 8080
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = data.aws_vpc.default.id

  health_check {
    path                = "/" # the UI is served without sign-in
    matcher             = "200"
    interval            = 30
    healthy_threshold   = 2
    unhealthy_threshold = 3
  }
}

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.procureiq.arn
  port              = 80
  protocol          = "HTTP"

  default_action {
    type             = var.certificate_arn == "" ? "forward" : "redirect"
    target_group_arn = var.certificate_arn == "" ? aws_lb_target_group.app.arn : null

    dynamic "redirect" {
      for_each = var.certificate_arn == "" ? [] : [1]
      content {
        protocol    = "HTTPS"
        port        = "443"
        status_code = "HTTP_301"
      }
    }
  }
}

resource "aws_lb_listener" "https" {
  count             = var.certificate_arn == "" ? 0 : 1
  load_balancer_arn = aws_lb.procureiq.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = var.certificate_arn

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.app.arn
  }
}
