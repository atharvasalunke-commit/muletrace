INSERT INTO accounts (id, holder_name, balance) VALUES
 (1,'Victim',200000), (2,'C',0),
 (3,'M1',0), (4,'M2',5000), (5,'M3',3000), (6,'M4',0), (7,'M5',0),
 (8,'Asha',60000), (9,'Ravi',45000), (10,'Meena',80000), (11,'Imran',30000),
 (12,'Priya',55000), (13,'John',40000), (14,'Kavita',70000), (15,'Arjun',35000),
 (16,'Sara',50000), (17,'Vikram',65000), (18,'Neha',25000), (19,'Dev',90000),
 (20,'Employer',10000), (21,'Client',500000),
 (22,'Staff1',2000), (23,'Staff2',2000), (24,'Staff3',2000), (25,'Staff4',2000), (26,'Staff5',2000), (27,'Staff6',2000), (28,'Staff7',2000), (29,'Staff8',2000), (30,'Staff9',2000), (31,'Staff10',2000),
 (32,'Victim2',200000), (33,'D',0), (34,'N1',0), (35,'N2',0), (36,'N3',0), (37,'N4',0), (38,'N5',0), (39,'Victim3',200000), (40,'E',0), (41,'P1',0), (42,'P2',0), (43,'P3',0), (44,'P4',0)
ON DUPLICATE KEY UPDATE balance = VALUES(balance), held_amount = 0, status = 'ACTIVE';
