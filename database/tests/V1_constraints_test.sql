\set ON_ERROR_STOP on

-- Run only on a freshly migrated test database. Keep the seed model active.
BEGIN;
DO $$
DECLARE
  test_user uuid;
  test_model uuid;
  test_provider uuid;
  test_credential uuid;
  test_task uuid;
  test_publication uuid;
  plan_count integer;
  forbidden_column_count integer;
  refund_table_exists boolean;
BEGIN
  SELECT to_regclass('public.refund_orders') IS NOT NULL INTO refund_table_exists;
  IF NOT refund_table_exists THEN RAISE EXCEPTION 'refund_orders migration missing'; END IF;
  SELECT count(*) INTO plan_count FROM plan_versions
  WHERE (price_cents, grant_points) IN ((1000,500),(2000,1100),(5000,2500))
    AND expires_at = TIMESTAMPTZ '2099-12-31 23:59:59+08';
  IF plan_count <> 3 THEN RAISE EXCEPTION 'default plan data mismatch'; END IF;

  SELECT count(*) INTO forbidden_column_count FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'generation_tasks'
    AND column_name IN ('selected_model_id','model_id','provider_id');
  IF forbidden_column_count <> 0 THEN RAISE EXCEPTION 'task must bind a public version, not a caller-supplied provider'; END IF;

  INSERT INTO users(email,password_hash) VALUES ('Case@Test.local','hash') RETURNING id INTO test_user;
  BEGIN
    INSERT INTO users(email,password_hash) VALUES ('case@test.local','hash');
    RAISE EXCEPTION 'case-insensitive email uniqueness not enforced';
  EXCEPTION WHEN unique_violation THEN NULL; END;

  BEGIN
    INSERT INTO credit_accounts(user_id,available_points) VALUES (test_user,-1);
    RAISE EXCEPTION 'negative balance accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;

  INSERT INTO generation_tasks(user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,reserved_points)
  VALUES(test_user,'task-one','test','1:1','2K',1,10) RETURNING id INTO test_task;
  BEGIN
    INSERT INTO generation_tasks(user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count)
    VALUES(test_user,'task-one','duplicate','1:1','2K',1);
    RAISE EXCEPTION 'task idempotency uniqueness not enforced';
  EXCEPTION WHEN unique_violation THEN NULL; END;
  BEGIN
    UPDATE generation_tasks SET charged_points=11 WHERE id=test_task;
    RAISE EXCEPTION 'charge above reserve accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;

  INSERT INTO model_providers(code,name,protocol) VALUES ('test-provider','Test','openai_images') RETURNING id INTO test_provider;
  INSERT INTO provider_credentials(provider_id,encrypted_secret,fingerprint) VALUES(test_provider,'encrypted',repeat('a',64)) RETURNING id INTO test_credential;
  INSERT INTO models(provider_id,code,display_name,provider_model_id,status)
  VALUES(test_provider,'test-model','Test Model','provider-model','disabled') RETURNING id INTO test_model;
  UPDATE models SET status='active' WHERE id=test_model;
  IF EXISTS (SELECT 1 FROM image_publications) OR EXISTS (SELECT 1 FROM image_catalog WHERE default_id IS NOT NULL) THEN
    RAISE EXCEPTION 'an unpublished model leaked into the catalog';
  END IF;
  BEGIN
    UPDATE generation_tasks SET image_quote_id=gen_random_uuid() WHERE id=test_task;
    RAISE EXCEPTION 'incomplete publication snapshot accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;
  INSERT INTO image_publications(model_id,current_version) VALUES(test_model,1) RETURNING id INTO test_publication;
  INSERT INTO image_publication_versions(publication_id,version,display_name,adapter,provider_code,
      provider_model_id,reference_image,published_by)
    VALUES(test_publication,1,'Legacy','gpt_image_2','test-provider','gpt-image-2',true,'test');
  BEGIN
    UPDATE image_publication_versions SET adapter='gpt_image_2_quality' WHERE publication_id=test_publication;
    RAISE EXCEPTION 'draftless quality profile accepted under the legacy model id';
  EXCEPTION WHEN check_violation THEN NULL; END;
  BEGIN
    UPDATE image_publication_versions SET adapter='gpt_image_25',provider_model_id='gpt-image-2.5-flare'
      WHERE publication_id=test_publication;
    RAISE EXCEPTION 'unbound 2.5 profile accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;
  INSERT INTO model_endpoints(model_id,credential_id,role,node_name,protocol,base_url)
  VALUES(test_model,test_credential,'primary','primary','openai_images','https://example.invalid');
  BEGIN
    INSERT INTO model_endpoints(model_id,credential_id,role,node_name,protocol,base_url)
    VALUES(test_model,test_credential,'primary','second','openai_images','https://example.invalid');
    RAISE EXCEPTION 'second primary endpoint accepted';
  EXCEPTION WHEN unique_violation THEN NULL; END;

  BEGIN
    INSERT INTO plan_versions(plan_id,version,price_cents,grant_points,expires_at)
    SELECT id,99,1,1,TIMESTAMPTZ '2099-12-31 23:59:58+08' FROM plans LIMIT 1;
    RAISE EXCEPTION 'invalid deadline accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;

  BEGIN
    INSERT INTO refund_orders(external_order_no,user_id,idempotency_key,refund_points)
    VALUES ('refund-test',test_user,'refund-test-key',-1);
    RAISE EXCEPTION 'negative refund points accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;
END $$;
ROLLBACK;

SELECT 'database constraints passed' AS result;
