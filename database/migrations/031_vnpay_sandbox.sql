SET XACT_ABORT ON;
BEGIN TRANSACTION;
DECLARE @name sysname, @drop nvarchar(400);
SELECT @name=name FROM sys.check_constraints
WHERE parent_object_id=OBJECT_ID('dbo.PaymentIntents') AND definition LIKE '%Simulator%' AND definition NOT LIKE '%VnpaySandbox%';
IF @name IS NOT NULL
BEGIN
    SET @drop='ALTER TABLE dbo.PaymentIntents DROP CONSTRAINT '+QUOTENAME(@name);
    EXEC (@drop);
    ALTER TABLE dbo.PaymentIntents WITH CHECK ADD CONSTRAINT CK_PaymentIntents_Method CHECK (method IN ('Cash','ManualTransfer','Simulator','VnpaySandbox'));
END;
SET @name=NULL;
SELECT @name=name FROM sys.check_constraints
WHERE parent_object_id=OBJECT_ID('dbo.PaymentEntries') AND definition LIKE '%Simulator%' AND definition NOT LIKE '%VnpaySandbox%';
IF @name IS NOT NULL
BEGIN
    SET @drop='ALTER TABLE dbo.PaymentEntries DROP CONSTRAINT '+QUOTENAME(@name);
    EXEC (@drop);
    ALTER TABLE dbo.PaymentEntries WITH CHECK ADD CONSTRAINT CK_PaymentEntries_Method CHECK (method IN ('Cash','ManualTransfer','Simulator','VnpaySandbox'));
END;
COMMIT TRANSACTION;
