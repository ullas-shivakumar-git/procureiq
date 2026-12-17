output "app_url" {
  value = local.origin
}

output "ecr_repository_url" {
  description = "Push the image here: see the README's AWS section"
  value       = aws_ecr_repository.procureiq.repository_url
}

output "tokens_command" {
  description = "Prints the users' bearer tokens (and the other secrets): keep the output private"
  value       = "aws secretsmanager get-secret-value --region ${var.region} --secret-id ${aws_secretsmanager_secret.app.name} --query SecretString --output text"
}

output "logs_command" {
  value = "aws logs tail ${aws_cloudwatch_log_group.procureiq.name} --region ${var.region} --follow"
}
