INSERT INTO accounts (id, holder_name, balance)
SELECT :start + s.id, s.name, s.balance FROM (VALUES
 ROW(1,'Victim',200000), ROW(2,'C',0),
 ROW(3,'M1',0), ROW(4,'M2',5000), ROW(5,'M3',3000), ROW(6,'M4',0), ROW(7,'M5',0),
 ROW(8,'Asha',60000), ROW(9,'Ravi',45000), ROW(10,'Meena',80000), ROW(11,'Imran',30000),
 ROW(12,'Priya',55000), ROW(13,'John',40000), ROW(14,'Kavita',70000), ROW(15,'Arjun',35000),
 ROW(16,'Sara',50000), ROW(17,'Vikram',65000), ROW(18,'Neha',25000), ROW(19,'Dev',90000),
 ROW(20,'Employer',10000), ROW(21,'Client',500000),
 ROW(22,'Staff1',2000), ROW(23,'Staff2',2000), ROW(24,'Staff3',2000), ROW(25,'Staff4',2000), ROW(26,'Staff5',2000), ROW(27,'Staff6',2000), ROW(28,'Staff7',2000), ROW(29,'Staff8',2000), ROW(30,'Staff9',2000), ROW(31,'Staff10',2000),
 ROW(32,'Victim2',200000), ROW(33,'D',0), ROW(34,'N1',0), ROW(35,'N2',0), ROW(36,'N3',0), ROW(37,'N4',0), ROW(38,'N5',0), ROW(39,'Victim3',200000), ROW(40,'E',0), ROW(41,'P1',0), ROW(42,'P2',0), ROW(43,'P3',0), ROW(44,'P4',0)
) AS s (id, name, balance)
ON DUPLICATE KEY UPDATE balance = s.balance, held_amount = 0, status = 'ACTIVE'
