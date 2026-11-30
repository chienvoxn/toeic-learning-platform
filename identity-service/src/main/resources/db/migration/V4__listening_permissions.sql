INSERT INTO identity_permissions VALUES
  ('listening:private:write','Create and manage own private listening lessons and media');
INSERT INTO identity_role_permissions VALUES
  ('LEARNER','listening:private:write'),
  ('TEACHER','listening:private:write'),
  ('ADMIN','listening:private:write');
