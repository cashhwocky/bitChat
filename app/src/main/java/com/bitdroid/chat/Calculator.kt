package com.bitdroid.chat

import java.math.BigDecimal
import java.math.MathContext

/** A bounded, offline arithmetic parser. No dynamic code evaluation. */
object Calculator {
    private val mc=MathContext.DECIMAL128
    fun answer(question:String):String? {
        if(question.length>256) return null
        val input=question.trim()
            .replace(Regex("^(?i:(?:please\\s+)?(?:what\\s+is|what's|calculate|compute|evaluate|solve)\\s+)"),"")
            .replace(Regex("(?i)\\s+divided\\s+by\\s+"),"/")
            .replace(Regex("(?i)\\s+multiplied\\s+by\\s+"),"*")
            .replace(Regex("(?i)\\s+times\\s+"),"*")
            .replace(Regex("(?i)\\s+plus\\s+"),"+")
            .replace(Regex("(?i)\\s+minus\\s+"),"-")
            .replace('×','*').replace('÷','/').replace('−','-')
            .trimEnd('?', '=', ' ').trim()
        if(input.isBlank() || !input.matches(Regex("[0-9.\\s()+*/^%\\-]+")) || !input.any{it.isDigit()} || !input.any{it in "+-*/^%"}) return null
        return try {
            val result=Parser(input).parse().stripTrailingZeros().toPlainString()
            "$input = $result"
        } catch(e:ArithmeticException) { "This expression is undefined or outside the calculator's supported range." }
        catch(e:IllegalArgumentException) { null }
    }
    private class Parser(val s:String) {
        var i=0
        fun skip(){while(i<s.length && s[i].isWhitespace()) i++}
        fun eat(c:Char):Boolean {skip();if(i<s.length&&s[i]==c){i++;return true};return false}
        fun parse():BigDecimal {val v=expr();skip();require(i==s.length);return v}
        fun expr():BigDecimal {
            var v=term()
            while(true) v=when {eat('+')->v.add(term(),mc);eat('-')->v.subtract(term(),mc);else->return v}
        }
        fun term():BigDecimal {
            var v=unary()
            while(true) v=when {eat('*')->v.multiply(unary(),mc);eat('/')->v.divide(unary(),mc);eat('%')->v.remainder(unary(),mc);else->return v}
        }
        fun unary():BigDecimal = when {eat('+')->unary();eat('-')->unary().negate(mc);else->power()}
        fun power():BigDecimal {
            val base=atom()
            if(!eat('^'))return base
            val exponent=unary().intValueExact()
            if(exponent !in -50..50) throw ArithmeticException("Exponent out of range")
            return if(exponent>=0)base.pow(exponent,mc) else BigDecimal.ONE.divide(base.pow(-exponent,mc),mc)
        }
        fun atom():BigDecimal {
            if(eat('(')){val v=expr();require(eat(')'));return v}
            skip();val start=i
            while(i<s.length&&(s[i] in '0'..'9'||s[i]=='.'))i++
            require(i>start)
            val value=BigDecimal(s.substring(start,i),mc)
            return value
        }
    }
}
