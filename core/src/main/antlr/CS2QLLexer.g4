// CS2QL v1 lexer. The language is defined in docs/language.md ("Lexical structure").
// Keywords are case-insensitive. The lexer takes the longest match, so 2025-03-01 is a DATE, 2-1 a SCORE and 9z
// a NAME. Words such as winner or maps are keywords here but can still be field and function names: the parser's
// `ident` rule accepts them.
lexer grammar CS2QLLexer;

options { caseInsensitive = true; }

SERIES   : 'series' ;
MAPS     : 'maps' ;
BO1      : 'bo1' ;
BO3      : 'bo3' ;
BO5      : 'bo5' ;
POV      : 'pov' ;
ANY      : 'any' ;
WINNER   : 'winner' ;
LOSER    : 'loser' ;
STRONGER : 'stronger' ;
WEAKER   : 'weaker' ;
PICKER   : 'picker' ;
MAP      : 'map' ;
VETO     : 'veto' ;
WHERE    : 'where' ;
MEASURE  : 'measure' ;
COUNT    : 'count' ;
AVG      : 'avg' ;
GROUP    : 'group' ;
BY       : 'by' ;
CONTROL  : 'control' ;
STRENGTH : 'strength' ;
OR       : 'or' ;
AND      : 'and' ;
NOT      : 'not' ;
IN       : 'in' ;
CONTAINS : 'contains' ;
BETWEEN  : 'between' ;
TRUE     : 'true' ;
FALSE    : 'false' ;

DATE     : DIGIT DIGIT DIGIT DIGIT '-' DIGIT DIGIT '-' DIGIT DIGIT ;
SCORE    : DIGIT '-' DIGIT ;
INTEGER  : DIGIT+ ;
NAME     : [a-z0-9_]* [a-z] [a-z0-9_]* ;
STRING   : '"' ( '\\"' | '\\\\' | ~["\\\r\n] )* '"' ;

NEQ      : '!=' ;
LE       : '<=' ;
GE       : '>=' ;
EQ       : '=' ;
LT       : '<' ;
GT       : '>' ;
TILDE    : '~' ;
LPAREN   : '(' ;
RPAREN   : ')' ;
LBRACK   : '[' ;
RBRACK   : ']' ;
LBRACE   : '{' ;
RBRACE   : '}' ;
COMMA    : ',' ;
DOT      : '.' ;
MINUS    : '-' ;  // only before an integer: streak(t) <= -2

COMMENT  : '#' ~[\r\n]* -> skip ;
WS       : [ \t\r\n]+ -> skip ;

// Anything else becomes a token the parser can't use, so it's reported as a syntax error with its position.
UNEXPECTED : . ;

fragment DIGIT : [0-9] ;
