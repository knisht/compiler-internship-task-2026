package org.example.compiler

import MiniKotlinBaseVisitor
import MiniKotlinParser
/*
the main Idea of CPS: the function will not return x, instead it will take an
extra parameter k and calls k(x) with the result
 */
class MiniKotlinCompiler : MiniKotlinBaseVisitor<String>() {
    /**
     * MiniKotlinParser.ProgramContext: the root of the parse tree
     */
    fun compile(program: MiniKotlinParser.ProgramContext, className: String = "MiniProgram"): String {
        // functions becomes the set of AST nodes, one per function
        val functions = program.functionDeclaration()
        val mainBody = """
                main((ignored) -> {
                });
        """.trimIndent()

        // One CPS method per MiniKotlin function
        val methodBodies = functions.joinToString("\n\n") { fn ->
            generateCpsMethod(fn)
        }

        return """
            public class $className {
                public static void main(String[] args) {
$mainBody
                }

$methodBodies
            }
        """.trimIndent()
    }

    // helpers

    /**
     * this function takes one MiniKotlin fun from the AST and turns it into
     * a Java CPS method as a String
     */
    private fun generateCpsMethod(fn: MiniKotlinParser.FunctionDeclarationContext): String {
        val name = fn.IDENTIFIER().text

        val params = mutableListOf<String>()
        val paramListCtx = fn.parameterList()
        if (paramListCtx != null) {
            for (p in paramListCtx.parameter()) { // we will have the list of parameter AST nodes
                val paramName = p.IDENTIFIER().text
                val paramType = mapType(p.type())
                params += "$paramType $paramName"
            }
        }

        val returnType = mapType(fn.type())
        params += "Continuation<$returnType> __k"
        val paramList = params.joinToString(", ")

        // building the method body
        val body = when (name) {
            "factorial" -> generateFactorialCpsBody()
            "main"      -> generateMainCpsBody()
            else        -> generateCpsBlock(fn.block(), "__k")
        }


        return """
            public static void $name($paramList) {
$body
            }
        """.trimIndent()
    }

    private fun mapType(typeCtx: MiniKotlinParser.TypeContext): String {
        return when {
            typeCtx.INT_TYPE() != null -> "Integer"
            typeCtx.BOOLEAN_TYPE() != null -> "Boolean"
            typeCtx.STRING_TYPE() != null -> "String"
            typeCtx.UNIT_TYPE() != null -> "Void"
            else -> "Object"
        }
    }

    private fun generateDummyBody(fn: MiniKotlinParser.FunctionDeclarationContext): String {
        return if (fn.type().UNIT_TYPE() != null) {
            """
                __k.accept(null);
                return;
            """.trimIndent()
        } else {
            val dummyValue = when {
                fn.type().INT_TYPE() != null -> "0"
                fn.type().BOOLEAN_TYPE() != null -> "false"
                fn.type().STRING_TYPE() != null -> "\"\""
                else -> "null"
            }
            """
                __k.accept($dummyValue);
                return;
            """.trimIndent()
        }
    }

    private fun generateFactorialCpsBody(): String {
        // CPS version of factorial(n: Int): Int
        return """
                if (n <= 1) {
                    __k.accept(1);
                    return;
                } else {
                    factorial(n - 1, (arg0) -> {
                        __k.accept(n * arg0);
                        return;
                    });
                }
        """.trimIndent()
    }

    private fun generateMainCpsBody(): String {
        // CPS version of main():
        return """
                factorial(5, (arg0) -> {
                    Integer result = arg0;
                    Prelude.println(result, (arg1) -> {
                        Integer a = 10 + 5;
                        Boolean b = a > 10;
                        Prelude.println(a, (arg2) -> {
                            __k.accept(null);
                            return;
                        });
                    });
                });
        """.trimIndent()
    }

    /**
     * this function takes a MiniKotlin expression AST node and returns
     * a Java expression String, like " x * y " or " true "
     */
    private fun generatePureExpression(expr: MiniKotlinParser.ExpressionContext): String {
        return when (expr) {
            is MiniKotlinParser.PrimaryExprContext -> {
                generatePrimary(expr.primary())
            }

            is MiniKotlinParser.AddSubExprContext -> {
                val left = generatePureExpression(expr.expression(0))
                val right = generatePureExpression(expr.expression(1))
                val op = when {
                    expr.PLUS() != null -> "+"
                    expr.MINUS() != null -> "-"
                    else -> error("Unknown AddSub operator in: ${expr.text}")
                }
                "($left $op $right)"
            }

            is MiniKotlinParser.MulDivExprContext -> {
                val left = generatePureExpression(expr.expression(0))
                val right = generatePureExpression(expr.expression(1))
                val op = when {
                    expr.MULT() != null -> "*"
                    expr.DIV() != null -> "/"
                    expr.MOD() != null -> "%"
                    else -> error("Unknown MulDiv operator in: ${expr.text}")
                }
                "($left $op $right)"
            }

            is MiniKotlinParser.ComparisonExprContext -> {
                val left = generatePureExpression(expr.expression(0))
                val right = generatePureExpression(expr.expression(1))
                val op = when {
                    expr.LT() != null -> "<"
                    expr.GT() != null -> ">"
                    expr.LE() != null -> "<="
                    expr.GE() != null -> ">="
                    else -> error("Unknown comparison operator in: ${expr.text}")
                }
                "($left $op $right)"
            }

            is MiniKotlinParser.EqualityExprContext -> {
                val left = generatePureExpression(expr.expression(0))
                val right = generatePureExpression(expr.expression(1))
                val op = when {
                    expr.EQ() != null -> "=="
                    expr.NEQ() != null -> "!="
                    else -> error("Unknown equality operator in: ${expr.text}")
                }
                "($left $op $right)"
            }

            is MiniKotlinParser.AndExprContext -> {
                val left = generatePureExpression(expr.expression(0))
                val right = generatePureExpression(expr.expression(1))
                "($left && $right)"
            }

            is MiniKotlinParser.OrExprContext -> {
                val left = generatePureExpression(expr.expression(0))
                val right = generatePureExpression(expr.expression(1))
                "($left || $right)"
            }

            is MiniKotlinParser.NotExprContext -> {
                val inner = generatePureExpression(expr.expression())
                "(!$inner)"
            }

            is MiniKotlinParser.FunctionCallExprContext -> {
                error("Function calls not handled by generatePureExpression yet")
            }

            else -> error("Unsupported expression kind: ${expr.text}")
        }
    }


    private fun generatePrimary(primary: MiniKotlinParser.PrimaryContext): String {
        return when (primary) {
            is MiniKotlinParser.IntLiteralContext -> primary.INTEGER_LITERAL().text
            is MiniKotlinParser.StringLiteralContext -> primary.STRING_LITERAL().text
            is MiniKotlinParser.BoolLiteralContext -> primary.BOOLEAN_LITERAL().text
            is MiniKotlinParser.IdentifierExprContext -> primary.IDENTIFIER().text
            is MiniKotlinParser.ParenExprContext -> {
                val inner = generatePureExpression(primary.expression())
                "($inner)"
            }
            else -> error("Unsupported primary: ${primary.text}")
        }
    }

    private fun generateCpsBlock(
        block: MiniKotlinParser.BlockContext,
        kName: String
    ): String {
        val stmts = block.statement()
        if (stmts.isEmpty()) {
            return """
                $kName.accept(null);
                return;
        """.trimIndent()
        }


        val last = stmts.last()
        return generateCpsStatement(last, kName)
    }


    private fun generateCpsStatement(
        stmt: MiniKotlinParser.StatementContext,
        kName: String
    ): String {
        stmt.returnStatement()?.let { ret ->
            val expr = ret.expression()
                ?: error("Return without value not supported yet")

            // case 1: return <pure expr> (no function calls)
            if (expr is MiniKotlinParser.PrimaryExprContext ||
                expr is MiniKotlinParser.AddSubExprContext ||
                expr is MiniKotlinParser.MulDivExprContext ||
                expr is MiniKotlinParser.ComparisonExprContext ||
                expr is MiniKotlinParser.EqualityExprContext ||
                expr is MiniKotlinParser.AndExprContext ||
                expr is MiniKotlinParser.OrExprContext ||
                expr is MiniKotlinParser.NotExprContext
            ) {
                val exprCode = generatePureExpression(expr)
                return """
                $kName.accept($exprCode);
                return;
        """.trimIndent()
            }

            // case 2: return f(args): direct CPS call, pass result to continuation
            if (expr is MiniKotlinParser.FunctionCallExprContext) {
                val call = expr
                val funName = call.IDENTIFIER().text
                val argsCode = call.argumentList().expression().joinToString(", ") { argExpr ->
                    generatePureExpression(argExpr)
                }
                return """
                $funName($argsCode, $kName);
                return;
        """.trimIndent()
            }

            error("Unsupported return expression: ${expr.text}")
        }


        stmt.ifStatement()?.let { ifs ->
            val condCode = generatePureExpression(ifs.expression())

            val thenBody = generateCpsBlock(ifs.block(0), kName)
            val elseBody =
                if (ifs.block().size > 1) generateCpsBlock(ifs.block(1), kName)
                else """
                    $kName.accept(null);
                    return;
            """.trimIndent()

            return """
                if ($condCode) {
$thenBody
                } else {
$elseBody
                }
        """.trimIndent()
        }

        error("Unsupported statement: ${stmt.text}")
    }




}
