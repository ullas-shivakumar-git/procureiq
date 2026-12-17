# RDS for PostgreSQL 16 ships pgvector; Flyway's V2 migration runs CREATE EXTENSION vector as the
# master user. Not publicly accessible, encrypted, and deletable in one step for a short-lived demo.

resource "random_password" "db" {
  length  = 32
  special = false
}

resource "aws_db_subnet_group" "procureiq" {
  name       = "procureiq"
  subnet_ids = data.aws_subnets.default.ids
}

resource "aws_db_instance" "procureiq" {
  identifier     = "procureiq"
  engine         = "postgres"
  engine_version = "16"
  instance_class = var.db_instance_class

  allocated_storage = 20
  storage_type      = "gp3"
  storage_encrypted = true

  db_name  = "procureiq"
  username = "procureiq"
  password = random_password.db.result

  db_subnet_group_name   = aws_db_subnet_group.procureiq.name
  vpc_security_group_ids = [aws_security_group.db.id]
  publicly_accessible    = false

  backup_retention_period = 1
  skip_final_snapshot     = true # demo data only; tear down with terraform destroy
  deletion_protection     = false
  apply_immediately       = true
}
