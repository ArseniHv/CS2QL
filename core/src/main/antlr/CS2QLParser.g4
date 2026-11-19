// CS2QL v1 parser. It accepts exactly the grammar in docs/language.md, with one difference made for better
// errors: `group by` takes any number of keys, and semantic analysis reports more than two as E404.
parser grammar CS2QLParser;

options { tokenVocab = CS2QLLexer; }

query : grain pov? whereClause? measureClause groupBy? control? EOF ;

grain  : kind=(SERIES | MAPS) format? ;
format : BO1 | BO3 | BO5 ;

pov : POV ident EQ role ;

role : ANY                                         # anyRole
     | WINNER                                      # winnerRole
     | LOSER                                       # loserRole
     | STRONGER                                    # strongerRole
     | WEAKER                                      # weakerRole
     | PICKER                                      # pickerRole
     | mapRef DOT field=(WINNER | LOSER | PICKER)  # mapRole
     | (NAME | STRING)                             # teamRole
     ;

whereClause   : WHERE expr ;
measureClause : MEASURE measureBody ;
measureBody   : COUNT       # countMeasure
              | AVG expr    # avgMeasure
              | expr        # rateMeasure
              ;
groupBy : GROUP BY expr (COMMA expr)* ;
control : CONTROL STRENGTH ;

expr    : andExpr (OR andExpr)* ;
andExpr : notExpr (AND notExpr)* ;
notExpr : NOT notExpr     # negation
        | predicate       # plainPredicate
        ;

predicate : value compareOp value            # comparePredicate
          | value IN value                   # inPredicate
          | value TILDE STRING               # matchPredicate
          | value CONTAINS STRING            # containsPredicate
          | value BETWEEN value AND value    # betweenPredicate
          | value                            # valuePredicate
          ;

compareOp : EQ | NEQ | LT | LE | GT | GE ;

value : literal               # literalValue
      | set                   # setValue
      | call                  # callValue
      | path                  # pathValue
      | LPAREN expr RPAREN    # parenValue
      ;

path : ident (DOT ident)*     # namePath
     | mapRef (DOT ident)?    # mapPath
     | vetoRef DOT ident      # vetoPath
     ;

mapRef  : MAP LBRACK INTEGER RBRACK ;
vetoRef : VETO LBRACK INTEGER RBRACK ;

call : ident LPAREN (expr (COMMA expr)*)? RPAREN (DOT ident)? ;
set  : LBRACE value (COMMA value)* RBRACE ;

literal : MINUS? INTEGER | DATE | SCORE | STRING | TRUE | FALSE ;

// Keywords that are also field, function or value names: maps(t), series.winner, map[1].picker, format = bo3.
ident : NAME | SERIES | MAPS | BO1 | BO3 | BO5 | WINNER | LOSER | STRONGER | WEAKER | PICKER ;
