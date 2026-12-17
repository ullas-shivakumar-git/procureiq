# One secret holds every credential the task needs. Users get random tokens, never the demo- ones:
# the app runs with PROCUREIQ_ALLOW_DEMO_TOKENS=false and refuses to start if a demo token slips in.

locals {
  users = {
    ASHA  = "asha"
    PRIYA = "priya"
    RAVI  = "ravi"
    BALA  = "bala"
    AGENT = "claude"
  }
}

resource "random_password" "token" {
  for_each = local.users
  length   = 40
  special  = false
}

resource "aws_secretsmanager_secret" "app" {
  name                    = "procureiq/app"
  recovery_window_in_days = 0 # delete at once on destroy, so the stack can be recreated
}

resource "aws_secretsmanager_secret_version" "app" {
  secret_id = aws_secretsmanager_secret.app.id
  secret_string = jsonencode(merge(
    {
      DB_PASSWORD   = random_password.db.result
      LLM_API_KEY   = var.llm_api_key
      EMBED_API_KEY = var.embedding_api_key
    },
    { for k, _ in local.users : "TOKEN_${k}" => random_password.token[k].result }
  ))
}
