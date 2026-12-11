package com.cereal.command.monitor.strategy

import com.cereal.command.monitor.models.ItemProperty

/** The stock amount or level in parentheses, with a leading space; empty when the item reports neither. */
internal fun ItemProperty.Stock.stockSuffix(): String = stockValue()?.let { " ($it)" }.orEmpty()

/** The stock amount or level, or plain "in stock" / "out of stock" when the item reports neither. */
internal fun ItemProperty.Stock.stockDescription(): String = stockValue() ?: if (isInStock) "in stock" else "out of stock"
